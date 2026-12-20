package calcite.data;

// Rendering and advancement shape from pinned MIT Calcite json/gson.calx and storage/progress.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Ordered Gson-style JSON output for saved progress. */
public final class ProgressJson {
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");

    private ProgressJson() {}

    /** Use source member order. Native keeps an existing version slot or appends a new one. */
    public static byte[] advancements(Map<String,?> members,int version,int byteLimit) throws CharacterCodingException {
        var root=new LinkedHashMap<String,Object>(members);
        root.put("DataVersion",new JsonReader.NumberToken(Integer.toString(version)));
        var bytes=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(encode(root,true,byteLimit)));
        if(bytes.remaining()>byteLimit) throw new IllegalArgumentException("progress document exceeds write limit");
        byte[] body=new byte[bytes.remaining()];
        bytes.get(body);
        return body;
    }

    public static String encode(Object value,boolean pretty) {
        return encode(value,pretty,Integer.MAX_VALUE);
    }

    private static String encode(Object value,boolean pretty,int limit) {
        var out=new StringBuilder();
        tree(out,value,pretty,0,limit);
        return out.toString();
    }

    private static void tree(StringBuilder out,Object value,boolean pretty,int depth,int limit) {
        if(limit!=Integer.MAX_VALUE && depth>=255 && (value instanceof Map<?,?> || value instanceof List<?>))
            throw new IllegalArgumentException("progress tree exceeds depth limit");
        checkLimit(out,limit);
        if(value==null) out.append("null");
        else if(value instanceof JsonReader.NumberToken token) {
            String text=token.text();
            if(limit!=Integer.MAX_VALUE && (text.length()>=1024 || !NUMBER.matcher(text).matches()))
                throw new IllegalArgumentException("invalid progress number");
            out.append(text);
        }
        else if(value instanceof Boolean flag) out.append(flag);
        else if(value instanceof String text) quote(out,text,pretty,limit);
        else if(value instanceof Map<?,?> map) {
            out.append('{');
            boolean any=false;
            for(var e:map.entrySet()) {
                if(pretty && e.getValue()==null) continue;
                if(any) out.append(',');
                newline(out,pretty,depth+1);
                if(!(e.getKey() instanceof String key)) throw new IllegalArgumentException("invalid progress object key");
                quote(out,key,pretty,limit);
                out.append(pretty?": ":":");
                tree(out,e.getValue(),pretty,depth+1,limit);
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
                tree(out,item,pretty,depth+1,limit);
                any=true;
            }
            if(any) newline(out,pretty,depth);
            out.append(']');
        } else throw new IllegalArgumentException("unrecognized progress value");
        checkLimit(out,limit);
    }

    private static void checkLimit(StringBuilder out,int limit) {
        if(out.length()>limit) throw new IllegalArgumentException("progress document exceeds write limit");
    }

    private static void newline(StringBuilder out,boolean pretty,int depth) {
        if(pretty) out.append('\n').append("  ".repeat(depth));
    }
    private static void quote(StringBuilder out,String value,boolean pretty,int limit) {
        out.append('"');
        for(int i=0;i<value.length();i++) {
            checkLimit(out,limit);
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
