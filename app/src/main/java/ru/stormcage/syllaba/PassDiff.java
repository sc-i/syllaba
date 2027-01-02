package ru.stormcage.syllaba;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.List;
import java.util.Map;

/** UTF-16 ranges for highlighting two unmodified transcripts. */
final class PassDiff {
    private PassDiff() {}

    private static final int MAX_CHARS = 65536, MAX_TOKENS = 8192, MAX_CELLS = 8 * 1024 * 1024;
    private static final int[][] NONE = new int[0][];

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{Nd}][\\p{L}\\p{M}\\p{Nd}]*");

    // A nonempty second pass can cover the entire recording but drop a name
    // or a sentence. Most losses are pure deletions. Check corrected
    // prefixes separately, without constructing a diff matrix on the IME thread.
    static boolean lostWords(String live, String checked) {
        if (live.isEmpty() || live.equals(checked)) return false;
        String a = Normalizer.normalize(live, Normalizer.Form.NFC);
        String b = Normalizer.normalize(checked, Normalizer.Form.NFC);
        Matcher before = WORD.matcher(a), after = WORD.matcher(b);
        boolean removed = false;
        while (after.find()) {
            int length = after.end() - after.start();
            for (;;) {
                if (!before.find()) return cutAfterCorrection(a, b);
                if (before.end() - before.start() == length
                        && a.regionMatches(true, before.start(), b, after.start(), length)) break;
                removed = true;
            }
        }
        return removed || before.find();
    }

    // One corrected word can mask a missing clause. Require independent
    // evidence in the tail so a stutter or a normal correction isn't a cut.
    // Limit this extra check to ordinary short dictations.
    private static boolean cutAfterCorrection(String live, String checked) {
        if (live.length() > 4096 || checked.length() >= live.length()) return false;
        Matcher left = WORD.matcher(live), right = WORD.matcher(checked);
        Set<String> known = new HashSet<>();
        int changes = 0, same = 0, consecutive = 0, longest = 0;
        while (right.find()) {
            if (!left.find()) return false;
            String a = left.group().toLowerCase(Locale.ROOT);
            String b = right.group().toLowerCase(Locale.ROOT);
            known.add(a);
            known.add(b);
            if (a.equals(b)) {
                same++;
                longest = Math.max(longest, ++consecutive);
            } else {
                if (++changes > 1 || !letters(a) || !letters(b)) return false;
                consecutive = 0;
            }
        }
        if (changes != 1 || same < 3 || longest < 2 || (consecutive == 0 && longest < 3)) return false;
        int count = 0, fresh = 0, size = 0;
        while (left.find()) {
            String word = left.group().toLowerCase(Locale.ROOT);
            if (!letters(word)) return false;
            count++;
            if (!known.add(word)) continue;
            int length = word.codePointCount(0, word.length());
            size += length;
            if (length >= 4) fresh++;
        }
        // A shorter matching prefix needs a longer missing clause.
        return count >= (longest >= 3 ? 3 : 4) && fresh >= 2 && size >= 12;
    }

    private static boolean letters(String word) {
        for (int i = 0; i < word.length();) {
            int c = word.codePointAt(i);
            if (!Character.isLetter(c)) return false;
            i += Character.charCount(c);
        }
        return true;
    }

    private static final class Token {
        final int start, end, id;

        Token(int start, int end, int id) {
            this.start = start;
            this.end = end;
            this.id = id;
        }
    }

    // Keep attached marks, skin tones, variation selectors, emoji tags and
    // joined pictographs together, even on Android versions with older Unicode data.
    private static boolean extension(int c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
            || type == Character.ENCLOSING_MARK || c >= 0x1f3fb && c <= 0x1f3ff
            || c >= 0xe0020 && c <= 0xe007f || c >= 0xfe00 && c <= 0xfe0f
            || c >= 0xe0100 && c <= 0xe01ef;
    }

    private static boolean regional(int c) {
        return c >= 0x1f1e6 && c <= 0x1f1ff;
    }

    private static boolean word(int c) {
        return Character.isLetterOrDigit(c) && !Character.isIdeographic(c);
    }

    private static Token[] tokenize(String s, Map<String, Integer> ids) {
        List<Token> tokens = new ArrayList<>();
        for (int i = 0; i < s.length();) {
            int start = i, first = s.codePointAt(i);
            i += Character.charCount(first);
            if (first == '\t' || Character.getType(first) == Character.SPACE_SEPARATOR) continue;
            if (tokens.size() >= MAX_TOKENS) return null;
            if (first == '\r' && i < s.length() && s.charAt(i) == '\n') i++;
            if (regional(first) && i < s.length() && regional(s.codePointAt(i))) i += 2;
            boolean letters = word(first);
            while (i < s.length()) {
                int c = s.codePointAt(i);
                if (c == 0x200d) {
                    i++;
                    if (i < s.length()) i += Character.charCount(s.codePointAt(i));
                } else if (extension(c) || letters && word(c)) {
                    i += Character.charCount(c);
                } else break;
            }
            String key = s.substring(start, i);
            Integer id = ids.get(key);
            if (id == null) {
                id = ids.size();
                ids.put(key, id);
            }
            tokens.add(new Token(start, i, id));
        }
        return tokens.toArray(new Token[0]);
    }

    /** Each row is [start, end) in before followed by [start, end) in after.
     * Horizontal spacing is ignored. Above budget, omit highlights rather than
     * paint a guessed range that can contain unchanged words. */
    static int[][] changes(String before, String after) {
        return changes(before,after,MAX_CELLS);
    }

    /** A local alternative may replace one exact, visibly selected change only.
     * The panel queries up to four variants on the UI thread. Bound alignment
     * work and suppress partial or multi-line candidates rather than guessing. */
    static String alternative(String draft,String other,int start,int end) {
        if(!eligible(draft,start,end) || other==null || other.length()>4096) return null;
        return fragment(other,changes(draft,other,128*1024),start,end);
    }

    private static boolean eligible(String draft,int start,int end) {
        return draft!=null && draft.length()<=4096 && start>=0 && end<=draft.length()
            && end>start && end-start<=64 && (start!=0 || end!=draft.length()) && singleLine(draft,start,end);
    }

    private static String fragment(String other,int[][] ranges,int start,int end) {
        for(int[] hunk:ranges) {
            if(hunk[0]!=start || hunk[1]!=end) continue;
            int left=hunk[2], right=hunk[3];
            if(left==right || right-left>64 || !singleLine(other,left,right)) return null;
            return other.substring(left,right);
        }
        return null;
    }

    static final class Change {
        final int start,end,number,total;
        Change(int start,int end,int number,int total) {
            this.start=start;
            this.end=end;
            this.number=number;
            this.total=total;
        }
    }

    /** A run of Shift+arrow events queries the same alignments. Keep just
     * the ranges for this selection gesture, never the alignment matrix. */
    static final class Alternatives {
        private final String draft;
        private final List<String> texts=new ArrayList<>();
        private final List<int[][]> ranges=new ArrayList<>();
        private static final class Candidate {
            final int start,end;
            final boolean usable,edited;

            Candidate(int[] hunk,boolean usable,boolean edited) {
                this.start=hunk[0];
                this.end=hunk[1];
                this.usable=usable;
                this.edited=edited;
            }
        }

        private final List<Candidate> stops=new ArrayList<>();
        private boolean indexed;
        private String protectedSource;

        Alternatives(String draft,String... variants) {
            this.draft=draft;
            if(draft.length()>4096) return;
            for(String other:variants) {
                if(other==null || other.isEmpty() || other.length()>4096 || other.equals(draft)
                        || texts.contains(other)) continue;
                texts.add(other);
                ranges.add(changes(draft,other,128*1024));
            }
        }

        String[] selected(int start,int end) {
            ArrayList<String> parts=new ArrayList<>();
            if(eligible(draft,start,end)) {
                for(int i=0;i<texts.size();i++) {
                    String part=fragment(texts.get(i),ranges.get(i),start,end);
                    if(part!=null && !parts.contains(part)) parts.add(part);
                }
            }
            return parts.toArray(new String[0]);
        }

        // A jump selects a fragment, never a replacement. A user's own edit is
        // not an ASR disagreement. After editing, exclude anything changed
        // relative to the rendered version, including overlapping alternatives.
        private void index(String original) {
            if(indexed && java.util.Objects.equals(protectedSource,original)) return;
            indexed=true;
            protectedSource=original;
            stops.clear();
            int protectedIndex=-1;
            if(original!=null && !draft.equals(original)) {
                protectedIndex=texts.indexOf(original);
                // Missing alignment can mean the text exceeded the work limit.
                if(protectedIndex<0 || ranges.get(protectedIndex).length==0) return;
            }
            ArrayList<Candidate> all=new ArrayList<>();
            java.text.BreakIterator chars=java.text.BreakIterator.getCharacterInstance();
            chars.setText(draft);
            for(int i=0;i<ranges.size();i++) {
                for(int[] h:ranges.get(i)) {
                    // A deleted word can leave a zero-width boundary inside
                    // a longer substitution. Keep that boundary as a veto.
                    if(h[0]==h[1] && i!=protectedIndex) continue;
                    boolean usable=i!=protectedIndex && eligible(draft,h[0],h[1])
                        && h[3]>h[2] && h[3]-h[2]<=64 && singleLine(texts.get(i),h[2],h[3])
                        && chars.isBoundary(h[0]) && chars.isBoundary(h[1]);
                    all.add(new Candidate(h,usable,i==protectedIndex));
                }
            }
            all.sort((a,b)->a.start!=b.start?Integer.compare(a.start,b.start):Integer.compare(a.end,b.end));
            for(int i=0;i<all.size();) {
                Candidate first=all.get(i++);
                int last=first.end;
                boolean valid=first.usable, blocked=first.edited;
                while(i<all.size() && all.get(i).start<last) {
                    Candidate next=all.get(i++);
                    // Coalesce identical spans. Different, intersecting spans
                    // do not have a single safe selection to navigate to.
                    blocked|=next.edited || next.start!=first.start || next.end!=first.end;
                    valid|=next.usable;
                    last=Math.max(last,next.end);
                }
                if(valid && !blocked) stops.add(first);
            }
        }

        Change adjacent(int anchor,int cursor,boolean backwards,String original) {
            int left=Math.min(anchor,cursor),right=Math.max(anchor,cursor);
            if(left<0 || right>draft.length() || ranges.isEmpty()) return null;
            index(original);
            int count=stops.size(), wrap=-1;
            for(int k=0;k<count;k++) {
                int i=backwards?count-1-k:k;
                Candidate h=stops.get(i);
                if(left<right && h.start<right && h.end>left) continue;
                if(wrap<0) wrap=i;
                if(backwards?h.start<left:h.end>right) return new Change(h.start,h.end,i+1,count);
            }
            if(wrap<0) return null;
            Candidate h=stops.get(wrap);
            return new Change(h.start,h.end,wrap+1,count);
        }
    }

    private static boolean singleLine(String text,int start,int end) {
        for(int i=start;i<end;i++) {
            char c=text.charAt(i);
            if(Character.isISOControl(c) || c=='\u2028' || c=='\u2029') return false;
        }
        return true;
    }

    private static int[][] changes(String before,String after,int budget) {
        if (before == null) before = "";
        if (after == null) after = "";
        if (before.length() > MAX_CHARS || after.length() > MAX_CHARS || before.equals(after)) return NONE;
        Map<String, Integer> ids = new HashMap<>();
        Token[] a = tokenize(before, ids), b = tokenize(after, ids);
        if (a == null || b == null) return NONE;
        int start = 0, n = a.length, m = b.length;
        while (start < n && start < m && a[start].id == b[start].id) start++;
        while (n > start && m > start && a[n - 1].id == b[m - 1].id) { n--; m--; }
        int width = m - start, cells = (n - start) * width;
        if (cells > budget) return NONE;

        // Longest common subsequence. Only keep one row of scores and one
        // bit per cell for the choice to skip a token from the first text.
        byte[] skip = new byte[(cells + 7) / 8];
        int[] scores = new int[width + 1];
        for (int i = n - 1; i >= start; i--) {
            int diagonal = 0;
            for (int j = width - 1; j >= 0; j--) {
                int down = scores[j];
                if (a[i].id == b[start + j].id) {
                    scores[j] = diagonal + 1;
                } else if (down >= scores[j + 1]) {
                    int cell = (i - start) * width + j;
                    skip[cell >> 3] |= (byte) (1 << (cell & 7));
                } else {
                    scores[j] = scores[j + 1];
                }
                diagonal = down;
            }
        }

        List<int[]> changes = new ArrayList<>();
        int i = start, j = start;
        while (i < n || j < m) {
            if (i < n && j < m && a[i].id == b[j].id) {
                i++;
                j++;
                continue;
            }
            int left = i, right = j;
            while (i < n && j < m && a[i].id != b[j].id) {
                int cell = (i - start) * width + j - start;
                if ((skip[cell >> 3] & (1 << (cell & 7))) != 0) i++;
                else j++;
            }
            if (i == n || j == m) { i = n; j = m; }
            int from = left < a.length ? a[left].start : before.length();
            int to = right < b.length ? b[right].start : after.length();
            changes.add(new int[] { from, left == i ? from : a[i - 1].end,
                                    to, right == j ? to : b[j - 1].end });
        }
        return changes.toArray(new int[0][]);
    }
}
