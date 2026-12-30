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
        words.clear();committedWords=0;wordEndMs=0;
        append(finalText, new JSONArray(json));
        committedWords=words.size();
        return finalText.toString().trim();
    }
}
