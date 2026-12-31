package ru.stormcage.syllaba;

import java.util.ArrayList;
import java.util.Locale;

/** Explicit local review choices. Offsets always refer to the unchanged draft. */
final class ReviewChoice {
    final String label, text;
    private ReviewChoice(String label,String text) {
        this.label=label;
        this.text=text;
    }

    private static void add(ArrayList<ReviewChoice> choices,String original,String label,String value) {
        if(value.equals(original)) return;
        for(ReviewChoice old:choices) if(value.equals(old.text)) return;
        choices.add(new ReviewChoice(label,value));
    }

    static ReviewChoice[] cases(String draft,int start,int end) {
        String part=selection(draft,start,end);
        if(part==null) return NONE;
        int first=-1;
        for(int p=0;p<part.length();) {
            int cp=part.codePointAt(p);
            if(Character.isLowerCase(cp) || Character.isUpperCase(cp) || Character.isTitleCase(cp)) {
                first=p;
                break;
            }
            p+=Character.charCount(cp);
        }
        if(first<0) return NONE;
        ArrayList<ReviewChoice> choices=new ArrayList<>(3);
        int after=part.offsetByCodePoints(first,1);
        // Keep intentional mixed case after the initial, including names such as GitHub.
        add(choices,part,"С заглавной",part.substring(0,first)
            +part.substring(first,after).toUpperCase(Locale.ROOT)+part.substring(after));
        add(choices,part,"строчными",part.toLowerCase(Locale.ROOT));
        add(choices,part,"ПРОПИСНЫМИ",part.toUpperCase(Locale.ROOT));
        return choices.toArray(new ReviewChoice[0]);
    }

    // Physical letter keys of the standard US and Russian desktop layouts.
    // Upper-case rows use their real Shift symbols, including brackets and quotes.
    private static final String US="`qwertyuiop[]asdfghjkl;'zxcvbnm,."
        +"~QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>";
    private static final String RU="ёйцукенгшщзхъфывапролджэячсмитьбю"
        +"ЁЙЦУКЕНГШЩЗХЪФЫВАПРОЛДЖЭЯЧСМИТЬБЮ";

    static ReviewChoice layout(String draft,int start,int end) {
        String part=selection(draft,start,end);
        // Only offer the operation when the entire proposed text fits the preview.
        if(part==null || part.length()>44) return null;
        String source=null;
        for(int i=0;i<part.length();i++) {
            char c=part.charAt(i);
            if(!Character.isLetter(c)) continue;
            String keys=RU.indexOf(c)>=0 ? RU : US.indexOf(c)>=0 ? US : null;
            if(keys==null || source!=null && source!=keys) return null;
            source=keys;
        }
        if(source==null) return null;
        String target=source==RU ? US : RU;
        StringBuilder preview=new StringBuilder(part.length());
        for(int i=0;i<part.length();i++) {
            char c=part.charAt(i);
            int key=source.indexOf(c);
            if(key>=0) preview.append(target.charAt(key));
            else if(c==' ' || c=='-' || c=='!' || c>='0' && c<='9') preview.append(c);
            else return null;
        }
        return new ReviewChoice(source==RU ? "RU → EN" : "EN → RU",preview.toString());
    }

    static ReviewChoice[] transforms(String draft,int start,int end) {
        ReviewChoice[] cases=cases(draft,start,end);
        ReviewChoice layout=layout(draft,start,end);
        if(layout==null) return cases;
        ReviewChoice[] options=java.util.Arrays.copyOf(cases,cases.length+1);
        options[cases.length]=layout;
        return options;
    }

    private static final ReviewChoice[] NONE=new ReviewChoice[0];

    static String selection(String draft,int start,int end) {
        if(start<0 || start>=end || end>draft.length() || end-start>1024) return null;
        String part=draft.substring(start,end);
        for(int p=0;p<part.length();) {
            int cp=part.codePointAt(p);
            if(Character.isISOControl(cp) || (cp>=0xd800 && cp<=0xdfff)
                    || cp==0xad || cp==0x061c || cp==0x200b || cp==0x200e || cp==0x200f
                    || (cp>=0x2028 && cp<=0x202e) || (cp>=0x2060 && cp<=0x206f)
                    || cp==0xfeff) return null;
            p+=Character.charCount(cp);
        }
        return part;
    }

    private static boolean wholePair(String core,char left,char right) {
        if(core.length()<3 || core.charAt(0)!=left || core.charAt(core.length()-1)!=right)
            return false;
        int depth=1;
        boolean content=false;
        for(int i=1;i<core.length()-1;i++) {
            char c=core.charAt(i);
            if(!Character.isSpaceChar(c)) content=true;
            if(c==left) depth++;
            if(c==right && --depth==0) return false;
        }
        return depth==1 && content;
    }

    /** Keep spaces from double-tap selections outside. Never consume a mark
     *  that isn't selected, or treat two sibling pairs as one wrapper. */
    static ReviewChoice[] pairs(String draft,int start,int end) {
        String part=selection(draft,start,end);
        if(part==null) return NONE;
        int from=0,to=part.length();
        while(from<to && Character.isSpaceChar(part.charAt(from))) from++;
        while(to>from && Character.isSpaceChar(part.charAt(to-1))) to--;
        if(from==to) return NONE;
        String core=part.substring(from,to);
        String before=part.substring(0,from),after=part.substring(to);
        ArrayList<ReviewChoice> choices=new ArrayList<>(3);
        String[] edges={"«»","()","[]"};
        String[] names={"Кавычки «…»","Круглые скобки","Квадратные скобки"};
        for(int i=0;i<edges.length;i++) {
            char l=edges[i].charAt(0),r=edges[i].charAt(1);
            if(wholePair(core,l,r)) {
                add(choices,part,"Снять "+edges[i],before+core.substring(1,core.length()-1)+after);
            } else if(core.charAt(0)!=l && core.charAt(core.length()-1)!=r
                    && !(start+from>0 && draft.charAt(start+from-1)==l)
                    && !(start+to<draft.length() && draft.charAt(start+to)==r)) {
                add(choices,part,names[i],before+l+core+r+after);
            }
        }
        return choices.toArray(new ReviewChoice[0]);
    }

    String caption() {
        // Avoid cutting through a combining sequence or a family emoji in a preview.
        return text.codePointCount(0,text.length())<=44 ? label+" · "+text : label;
    }
}
