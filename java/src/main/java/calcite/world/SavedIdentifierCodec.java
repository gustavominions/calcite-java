package calcite.world;

/** Saved-data Identifier.CODEC diagnostics, separate from command and file-path parsing. */
final class SavedIdentifierCodec {
    private SavedIdentifierCodec() {}
    /** Identifier.CODEC: an empty path is permitted, namespace ".." is not. */
    static String decode(String id){
        try{return parse(id);}
        catch(IllegalArgumentException invalid){
            throw new IllegalArgumentException("Not a valid resource location: "+id+" "+invalid.getMessage());
        }
    }

    /** Raw Identifier.parse used by TimerCallbacks' dispatch codec. */
    static String parse(String id){
        int colon=id.indexOf(':');
        String namespace=colon<=0?"minecraft":id.substring(0,colon);
        String path=colon<0?id:id.substring(colon+1);
        String whole=namespace+":"+path;
        String error=namespace.equals("..")||!namespace.matches("[a-z0-9_.-]+")?
                "Non [a-z0-9_.-] character in namespace of identifier: ":
                !path.matches("[a-z0-9/._-]*")?"Non [a-z0-9/._-] character in path of location: ":null;
        if(error==null)return whole;
        throw new IllegalArgumentException(escaped(error+whole));
    }
    private static String escaped(String text){
        var out=new StringBuilder();
        for(char c:text.toCharArray())switch(c){
            case '"' -> out.append('\\').append('"');
            case '\\' -> out.append("\\\\");
            case '\b' -> out.append("\\b");
            case '\f' -> out.append("\\f");
            case '\n' -> out.append("\\n");
            case '\r' -> out.append("\\r");
            case '\t' -> out.append("\\t");
            default -> {
                if(c<32||c>127)out.append(String.format("\\u%04X",(int)c));
                else out.append(c);
            }
        }
        return out.toString();
    }
}
