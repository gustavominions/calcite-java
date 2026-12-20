package calcite.world;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Historical Gson-compatible reader also used by file-layout progress documents. */
public final class HistoricalLenientText {
    private HistoricalLenientText() {}
    public static Object parse(String text) { return new Reader(text,false).read(); }
    static Object parseExact(String text) { return new Reader(text,true).read(); }
    public static Object parseProgress(String text) { return new Reader(text,true,true).read(); }
    private static boolean crosses(int from,int to) { return from*10<1650&&to*10>=1650; }

    static void sign(Map<String,Tag> fields,int from,int to) {
        if(!crosses(from,to)||!(fields.get("id") instanceof StringTag id)||!id.value().equals("Sign"))return;
        for(String key:List.of("Text1","Text2","Text3","Text4"))
            if(fields.get(key) instanceof StringTag s)fields.put(key,new StringTag(rewrite(s.value())));
    }
    static void book(Map<String,Tag> fields,String id,int from,int to) {
        if(!crosses(from,to)||!id.equals("minecraft:written_book")||!(fields.get("tag") instanceof CompoundTag tag)
                ||!(tag.children().get("pages") instanceof ListTag pages))return;
        var old=ChunkSidecarNbt.elements(pages);
        if(!old.stream().allMatch(v->v instanceof StringTag))return;
        var out=new ArrayList<Tag>();
        for(var v:old)out.add(new StringTag(rewrite(((StringTag)v).value())));
        var updated=new LinkedHashMap<>(tag.children());
        updated.put("pages",ChunkSidecarNbt.mixedList(out));
        fields.put("tag",new CompoundTag(updated));
    }
    private static String rewrite(String s) {
        if(s.isEmpty()||s.equals("null"))return HistoricalFlattenedEntities.textJson("");
        char first=s.charAt(0),last=s.charAt(s.length()-1);
        if(first=='"'&&last=='"'||first=='{'&&last=='}'||first=='['&&last==']') {
            try {
                Object value=parse(s);
                if(value instanceof String text)return HistoricalFlattenedEntities.textJson(text);
                if(value instanceof NumberToken n)return HistoricalFlattenedEntities.textJson(n.text());
                if(value instanceof Boolean b)return HistoricalFlattenedEntities.textJson(b.toString());
                return json(value);
            } catch(IllegalArgumentException ignored) { }
        }
        return HistoricalFlattenedEntities.textJson(s);
    }
    private static String quote(String s) {
        String full=HistoricalFlattenedEntities.textJson(s);
        return full.substring(8,full.length()-1);
    }
    // The historical stable writer orders UTF-8 keys by their scalar values.
    static int compareKeys(String a,String b) {
        int i=0,j=0;
        while(i<a.length() && j<b.length()) {
            int x=a.codePointAt(i),y=b.codePointAt(j);
            if(x!=y)return Integer.compare(x,y);
            i+=Character.charCount(x);j+=Character.charCount(y);
        }
        return Integer.compare(a.length()-i,b.length()-j);
    }
    private static String json(Object value) {
        if(value==null)return "null";
        if(value instanceof String s)return quote(s);
        if(value instanceof NumberToken n)return n.text();
        if(value instanceof Boolean b)return b.toString();
        var out=new StringBuilder();
        if(value instanceof List<?> list) {
            out.append('[');
            for(int i=0;i<list.size();i++) { if(i>0)out.append(',');out.append(json(list.get(i))); }
            return out.append(']').toString();
        }
        if(value instanceof Map<?,?> map) {
            out.append('{');boolean comma=false;
            var sorted=new TreeMap<String,Object>(HistoricalLenientText::compareKeys);
            map.forEach((k,v)->sorted.put((String)k,v));
            for(var e:sorted.entrySet()) {
                if(comma)out.append(',');comma=true;
                out.append(quote(e.getKey())).append(':').append(json(e.getValue()));
            }
            return out.append('}').toString();
        }
        throw new IllegalArgumentException("unknown JSON value");
    }

    public static final class Failure extends IllegalArgumentException {
        private final String syntax;
        Failure(String syntax) { super("invalid lenient JSON"); this.syntax=syntax; }
        public String syntax() { return syntax; }
    }

    private static final class Reader {
        private final String s;
        private final boolean exact;
        private final boolean progress;
        private int p;
        Reader(String s,boolean exact) { this(s,exact,false); }
        Reader(String s,boolean exact,boolean progress) {
            this.progress=progress;
            this.s=s;
            this.exact=exact;
            this.p=exact && s.startsWith("\uFEFF") ? 1 : 0;
        }
        private IllegalArgumentException bad() { return new Failure(null); }
        private String at(int offset,String path) {
            int line=1, start=0;
            for (int i=0;i<offset;i++) if (s.charAt(i)=='\n') { line++; start=i+1; }
            return " at line "+line+" column "+(offset-start+1)+" path "+path;
        }
        private Failure eof(String path) {
            return new Failure("java.io.EOFException: End of input"+at(s.length(),path));
        }
        private Failure trailing() {
            return new Failure("com.google.gson.stream.MalformedJsonException: Use JsonReader.setStrictness(Strictness.LENIENT) to accept malformed JSON"
                    +at(p+1,"$")+"\nSee https://github.com/google/gson/blob/main/Troubleshooting.md#malformed-json");
        }
        private char peek() { return p<s.length()?s.charAt(p):'\0'; }
        private static boolean whitespace(char c) { return c==' ' || c=='\t' || c=='\r' || c=='\n'; }
        private void space() {
            while(p<s.length()) {
                char c=peek();
                if(exact ? whitespace(c) : Character.isWhitespace(c)) { p++;continue; }
                if(c=='#'||c=='/'&&p+1<s.length()&&s.charAt(p+1)=='/') {
                    while(p<s.length()&&peek()!='\n'&&peek()!='\r')p++;
                } else if(c=='/'&&p+1<s.length()&&s.charAt(p+1)=='*') {
                    int end=s.indexOf("*/",p+2);
                    if(end<0)throw bad();
                    p=end+2;
                } else return;
            }
        }
        Object read() {
            if (!exact) {
                space(); Object result=value(0);
                space(); if (result!=null && p!=s.length()) throw trailing();
                return result;
            }
            space();
            if (s.startsWith(")]}'\n",p)) { p+=5; space(); }
            if (p==s.length()) return null;
            Object result=value(0);
            if (result==null) return null;
            while (p<s.length() && whitespace(peek())) p++;
            if (p!=s.length()) throw trailing();
            return result;
        }
        private Object value(int depth) {
            if(depth>64)throw bad();
            space();char c=peek();
            if(c=='{')return object(depth+1);
            if(c=='[')return array(depth+1);
            if(c=='"'||c=='\'')return quoted();
            String word=literal();
            if(word.equalsIgnoreCase("null"))return null;
            if(word.equalsIgnoreCase("true"))return true;
            if(word.equalsIgnoreCase("false"))return false;
            if((!progress || numberFitsReader(word)) && word.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))return new NumberToken(word);
            return word;
        }
        private static boolean numberFitsReader(String token) {
            if(token.length()>=1024)return false;
            int pos=token.startsWith("-")?1:0;
            long value=0;
            for(int i=pos;i<token.length();i++) {
                char c=token.charAt(i);
                if(c<'0'||c>'9')break;
                if(i>pos && value==0)return false;
                value=value*10-(c-'0');
            }
            return true;
        }
        private Map<String,Object> object(int depth) {
            p++;space();var out=new LinkedHashMap<String,Object>();
            if(p==s.length() && depth==1) throw eof("$.");
            if(peek()=='}') { p++;return out; }
            while(true) {
                space();char c=peek();
                String key=c=='"'||c=='\''?quoted():literal();
                space();c=peek();
                if(c!=':'&&c!='=')throw bad();
                p++;if(c=='='&&peek()=='>')p++;
                space();
                if (p==s.length() && depth==1) throw eof("$."+key);
                out.put(key,value(depth));space();c=peek();p++;
                if(c=='}')return out;
                if(c!=','&&c!=';')throw bad();
            }
        }
        private List<Object> array(int depth) {
            p++;space();var out=new ArrayList<Object>();
            if(peek()==']') { p++;return out; }
            while(true) {
                space();char c=peek();
                if(c==','||c==';'||c==']')out.add(null);
                else out.add(value(depth));
                space();c=peek();p++;
                if(c==']')return out;
                if(c!=','&&c!=';')throw bad();
            }
        }
        private String literal() {
            int start=p;
            while(p<s.length()&&"{}[]:,;=/#\\ \t\r\n\f".indexOf(peek())<0)p++;
            if(start==p)throw bad();
            String value=s.substring(start,p);
            return progress ? JsonReader.componentString(value) : value;
        }
        private String quoted() {
            char end=s.charAt(p++);var out=new StringBuilder();
            while(p<s.length()) {
                char c=s.charAt(p++);
                if(c==end)return progress ? JsonReader.componentString(out.toString()) : out.toString();
                if(c!='\\') { out.append(c);continue; }
                if(p==s.length())throw bad();
                c=s.charAt(p++);
                switch(c) {
                    case 'b' -> out.append('\b');case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');case 'r' -> out.append('\r');case 't' -> out.append('\t');
                    case 'u' -> {
                        if(p+4>s.length())throw bad();
                        if(progress)for(int i=0;i<4;i++) {
                            char h=s.charAt(p+i);
                            if(!(h>='0'&&h<='9'||h>='a'&&h<='f'||h>='A'&&h<='F'))throw bad();
                        }
                        try { out.append((char)Integer.parseInt(s.substring(p,p+4),16)); }
                        catch(NumberFormatException e) { throw bad(); }
                        p+=4;
                    }
                    case '"','\'','\\','/' -> out.append(c);
                    case '\n' -> { if (exact) out.append(c); }
                    default -> { if (exact) throw bad(); out.append(c); }
                }
            }
            throw bad();
        }
    }
}
