package calcite.command;

import java.util.Locale;

/** SharedSuggestionProvider matching for named arguments and resource IDs. */
public final class StockSuggestionMatches {
    private StockSuggestionMatches(){}
    public static boolean part(String pattern,String input) {
        for(int at=0;at<=input.length();) {
            if(input.startsWith(pattern,at))return true;
            int next=at;
            while(next<input.length()&&"._/".indexOf(input.charAt(next))<0)next++;
            if(next==input.length())return false;
            at=next+1;
        }
        return false;
    }

    public static boolean resource(String typed,String identifier) {
        String pattern=typed.toLowerCase(Locale.ROOT);
        int separator=identifier.indexOf(':');
        if(separator<0)throw new IllegalArgumentException("resource ID must be canonical");
        return pattern.indexOf(':')>=0?part(pattern,identifier):
                part(pattern,identifier.substring(0,separator))||part(pattern,identifier.substring(separator+1));
    }
}
