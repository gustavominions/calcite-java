package calcite.oracle;

// JSON document boundary from pinned MIT Calcite storage/progress.calx and json/gson.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

final class WorldFolderProgress {
    private WorldFolderProgress() {}

    static final class TextFailure extends IOException {
        private static final long serialVersionUID=1L;
        private final boolean syntax;
        TextFailure(boolean syntax) { super(syntax?"invalid JSON document":"invalid UTF-8");this.syntax=syntax; }
        boolean syntax() { return syntax; }
    }

    static Object decode(byte[] bytes) throws TextFailure {
        var chars=CharBuffer.allocate(bytes.length);
        var decoder=StandardCharsets.UTF_8.newDecoder();
        var status=decoder.decode(ByteBuffer.wrap(bytes),chars,true);
        chars.flip();
        String prefix=chars.toString();
        if(status.isError()) {
            // Only complete buffered chunks precede the decoding problem; a malformed byte past
            // the completed chunk does not supersede a syntax error already encountered there.
            int complete=prefix.length()/8192*8192;
            if(complete!=0) {
                String readable=prefix.substring(0,complete);
                if(readable.stripLeading().startsWith("null")) return null;
                try { JsonReader.parseDocument(readable); }
                catch(IllegalArgumentException wrong) {
                    String details=wrong.getMessage();
                    int at=details.lastIndexOf(" at character ");
                    if(at>=0) try {
                        int position=Integer.parseInt(details.substring(at+14));
                        if(position<complete-1024) throw new TextFailure(true);
                    } catch(NumberFormatException ignored) { /* no independent early offset */ }
                }
            }
            throw new TextFailure(false);
        }
        try { return JsonReader.parseDocument(prefix); }
        catch(IllegalArgumentException malformed) { throw new TextFailure(true); }
    }

    static Integer version(Object value) {
        if(!(value instanceof Map<?,?> fields) || !(fields.get("DataVersion") instanceof JsonReader.NumberToken version)) return 1343;
        String text=version.text();
        try {
            var decimal=new BigDecimal(text);
            if(Math.abs((long)decimal.scale())>=10_000) return null;
            return decimal.intValue();
        } catch(NumberFormatException bad) { return null; }
    }

    static String encode(Object value,boolean pretty) {
        var out=new StringBuilder();
        tree(out,value,pretty,0);
        return out.toString();
    }

    private static void tree(StringBuilder out,Object value,boolean pretty,int depth) {
        if(value==null) out.append("null");
        else if(value instanceof JsonReader.NumberToken token) out.append(token.text());
        else if(value instanceof Boolean flag) out.append(flag);
        else if(value instanceof String text) quote(out,text,pretty);
        else if(value instanceof Map<?,?> map) {
            out.append('{');
            boolean any=false;
            for(var e:map.entrySet()) {
                if(pretty && e.getValue()==null) continue;
                if(any) out.append(',');
                newline(out,pretty,depth+1);
                quote(out,(String)e.getKey(),pretty);
                out.append(pretty?": ":":");
                tree(out,e.getValue(),pretty,depth+1);
                any=true;
            }
            if(any) newline(out,pretty,depth);
            out.append('}');
        } else if(value instanceof List<?> list) {
            out.append('[');
            boolean any=false;
            for(Object item:list) {
                if(any) out.append(',');
                newline(out,pretty,depth+1);
                tree(out,item,pretty,depth+1);
                any=true;
            }
            if(any) newline(out,pretty,depth);
            out.append(']');
        } else throw new IllegalArgumentException("unrecognized progress value");
    }

    private static void newline(StringBuilder out,boolean pretty,int depth) {
        if(pretty) out.append('\n').append("  ".repeat(depth));
    }
    private static void quote(StringBuilder out,String value,boolean pretty) {
        out.append('"');
        for(int i=0;i<value.length();i++) {
            char c=value.charAt(i);
            switch(c) {
                case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t"); case '\b' -> out.append("\\b"); case '\f' -> out.append("\\f");
                default -> {
                    if(c<32 || c==0x2028 || c==0x2029 || pretty && "<>&='".indexOf(c)>=0) {
                        out.append("\\u");
                        String hex=Integer.toHexString(c);
                        out.append("0".repeat(4-hex.length())).append(hex);
                    } else out.append(c);
                }
            }
        }
        out.append('"');
    }
}
