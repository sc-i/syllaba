package ru.stormcage.syllaba;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Both candidates must be available to one decoder. The first seeds
 * recognition until the language detector has enough speech. */
final class LanguagePair {
    static List<String> options(Languages.Pack pack,String first) {
        ArrayList<String> result=new ArrayList<>();
        if(pack==null || first==null) return result;
        List<String> codes=pack.builtin()?Languages.choices("auto-all"):pack.codes;
        if(!first.isEmpty() && !codes.contains(first)) return result;
        for(String code:codes) {
            if(first.isEmpty()) {
                for(String next:codes) {
                    if(pack.accepts(Languages.mode(Arrays.asList(code,next)))) {
                        result.add(code);
                        break;
                    }
                }
            } else {
                String mode=Languages.mode(Arrays.asList(first,code));
                if(pack.accepts(mode)) result.add(mode);
            }
        }
        return result;
    }

    static String label(String first,String code) {
        if(first.isEmpty()) return Languages.label(code);
        return Prefs.displayCode(first)+" + "+Languages.label(Languages.choices(code).get(1));
    }
}
