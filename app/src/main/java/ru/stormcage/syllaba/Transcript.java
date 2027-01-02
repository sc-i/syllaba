package ru.stormcage.syllaba;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** TinyASR's partial event always supersedes the previous open sentence. */
final class Transcript {
    private final StringBuilder committed = new StringBuilder();
    String text = "";
    int stable;
    long wordEndMs;
    boolean missingOpening;
    static final class Word {
        final int from,to;
        final long start,end;
        final boolean joined;
        Word(int from,int to,long start,long end,boolean joined){
            this.from=from;this.to=to;this.start=start;this.end=end;this.joined=joined;
        }
    }
    private final java.util.ArrayList<Word> words=new java.util.ArrayList<Word>();
    private int committedWords;
    java.util.List<Word> boundaries(){
        return java.util.Collections.unmodifiableList(new java.util.ArrayList<Word>(words));
    }
    private void resetTail(){
        while(words.size()>committedWords)words.remove(words.size()-1);
        wordEndMs=words.isEmpty()?0:words.get(words.size()-1).end;
    }

    void events(String json) throws JSONException {
        JSONArray events = new JSONArray(json);
        for (int i = 0; i < events.length(); ++i) {
            JSONObject event = events.getJSONObject(i);
            switch (event.getString("type")) {
                case "replace":
                    committed.setLength(0);committedWords=0;
                    wordEndMs = 0;
                    // fall through to rebuild the whole paragraph-formatted transcript
                case "commit":
                    resetTail();
                    append(committed, event.optJSONArray("words"));
                    committedWords=words.size();
                    stable = committed.length();
                    text = committed.toString();
                    break;
                case "partial":
                    resetTail();
                    StringBuilder next = new StringBuilder(committed);
                    append(next, event.optJSONArray("open"));
                    stable = next.length();
                    append(next, event.optJSONArray("tail"));
                    text = next.toString();
                    break;
            }
        }
    }

    private void append(StringBuilder out, JSONArray words) throws JSONException {
        if (words == null)
            return;
        for (int i = 0; i < words.length(); ++i) {
            JSONObject w = words.getJSONObject(i);
            String part = w.getString("text");
            if (part.isEmpty())
                continue;
            boolean line = part.charAt(0) == '\n';
            if (out.length() > 0 && !line && out.charAt(out.length() - 1) != '\n' && !w.optBoolean("join"))
                out.append(' ');
            if (out.length() > 0 || !line) {
                int from=out.length();
                out.append(part);
                long start=Math.max(0,Math.round(1000*w.optDouble("start",wordEndMs/1000.0)));
                long end=Math.max(start,Math.round(1000*w.optDouble("end",start/1000.0)));
                this.words.add(new Word(from,out.length(),start,end,w.optBoolean("join")));
                wordEndMs=Math.max(wordEndMs,end);
            }
        }
    }

    String refined(String json) throws JSONException {
        StringBuilder finalText = new StringBuilder();
        JSONArray result = new JSONArray(json);
        missingOpening = result.length() > 0 && result.getJSONObject(0).optBoolean("missingOpening");
        // A tentative reply may have no verified opening. Keep any earlier
        // live sentence for review, excluding words overlapping the reply.
        // Never prepend a partial to a normal, verified final result.
        final long guardMs = 120; // Three acoustic frames on either side of the cut.
        int keep = 0;
        if (missingOpening && committed.length() > 0) {
            long reply = Math.round(1000 * result.getJSONObject(0).optDouble("start", 0));
            for (int i = 0; i < committedWords; i++) {
                Word w = words.get(i);
                if (w.end <= 0 || w.end > reply - guardMs || w.to > committed.length()) break;
                if (i + 1 == committedWords || words.get(i + 1).start >= reply - guardMs)
                    keep = i + 1;
            }
        }
        if (keep > 0) finalText.append(committed, 0, words.get(keep - 1).to);
        committed.setLength(0);
        committedWords = keep;
        resetTail();
        append(finalText, result);
        committedWords=words.size();
        return finalText.toString().trim();
    }
}
