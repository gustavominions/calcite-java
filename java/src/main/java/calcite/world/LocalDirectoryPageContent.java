package calcite.world;

// Native plugin/directory_listing.calx description_of/translations_of,
// directory_canonical.parse_strict and plugin/escape.calx hidden.
import calcite.data.JsonReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

/** Normalized, explicitly checked local page text. No directory listing
 * approval, plugin trust, extraction or publishing authority. */
public record LocalDirectoryPageContent(Optional<String> description,
        Optional<Map<String,Map<String,String>>> translations){
    static final int DESCRIPTION_MAX=20000,DESCRIPTION_BYTES=4*DESCRIPTION_MAX,TRANSLATIONS_BYTES=450000;
    private static final int TEXT_MAX=256;
    private static final Set<String> LOCALES=Set.of("en","zh","ja","es","pt","nb","sv");
    public LocalDirectoryPageContent{
        Objects.requireNonNull(description);
        translations=translations.map(source->{
            var ordered=new LinkedHashMap<String,Map<String,String>>();
            source.forEach((locale,fields)->ordered.put(locale,Collections.unmodifiableMap(new LinkedHashMap<>(fields))));
            return Collections.unmodifiableMap(ordered);
        });
    }

    private static String utf8(byte[] bytes,String failure)throws IOException{
        try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException invalid){throw new IOException(failure);}
    }
    private static boolean between(int c,int start,int end){return c>=start&&c<=end;}
    /** Native exact Unicode 16 Default_Ignorable_Code_Point ranges plus
     * legacy controls, not the JDK's version-dependent FORMAT category. */
    private static boolean hidden(int c){
        return c<0x20||between(c,0x7f,0x9f)||c==0xa7||c==0x2028||c==0x2029||between(c,0xfff9,0xfffb)
                ||c==0x00ad||c==0x034f||c==0x061c||c==0x115f||c==0x1160||c==0x17b4||c==0x17b5
                ||between(c,0x180b,0x180f)||between(c,0x200b,0x200f)||between(c,0x202a,0x202e)||between(c,0x2060,0x206f)
                ||c==0x3164||between(c,0xfe00,0xfe0f)||c==0xfeff||c==0xffa0||between(c,0xfff0,0xfff8)
                ||between(c,0x1bca0,0x1bca3)||between(c,0x1d173,0x1d17a)||between(c,0xe0000,0xe0fff);
    }
    private static boolean blank(int c){
        return c==0x20||c==0xa0||c==0x1680||between(c,0x2000,0x200a)||c==0x202f||c==0x205f||c==0x3000;
    }
    private static final String HIDDEN="it has a control, invisible or direction-changing character",CR="it has a CR that isn't before an LF";
    private static String tooLong(int max){return "it's over "+max+" characters";}
    static String shortText(String text)throws IOException{
        boolean shown=false;int count=0;
        for(int at=0;at<text.length();){
            int c=text.codePointAt(at);at+=Character.charCount(c);count++;
            if(hidden(c))throw new IOException(HIDDEN);
            if(!blank(c))shown=true;
        }
        if(!shown)throw new IOException("it's blank");
        if(count>TEXT_MAX)throw new IOException(tooLong(TEXT_MAX));
        return text;
    }
    private static String longText(String text)throws IOException{return longText(text,DESCRIPTION_MAX);}
    static String longText(String text,int max)throws IOException{
        boolean shown=false,cr=false;int count=0;
        for(int at=0;at<text.length();){
            int c=text.codePointAt(at);at+=Character.charCount(c);
            if(cr&&c!=10)throw new IOException(CR);
            cr=c==13;if(cr)continue;
            if(c!=9&&c!=10){
                if(hidden(c))throw new IOException(HIDDEN);
                if(!blank(c))shown=true;
            }
            if(++count>max)throw new IOException(tooLong(max));
        }
        if(cr)throw new IOException(CR);
        if(!shown)throw new IOException("it's blank");
        return text.replace("\r\n","\n");
    }
    static String description(byte[] bytes)throws IOException{
        if(bytes.length>DESCRIPTION_BYTES)throw new IOException(tooLong(DESCRIPTION_MAX));
        return longText(utf8(bytes,"it isn't UTF-8"));
    }
    static Map<String,Map<String,String>> translations(byte[] bytes)throws IOException{
        if(bytes.length>TRANSLATIONS_BYTES)throw new IOException("exceeds "+TRANSLATIONS_BYTES+" bytes");
        Object value;
        try{value=JsonReader.parseDirectoryTree(utf8(bytes,"translations must be UTF-8"));}
        catch(IllegalArgumentException invalid){throw new IOException(invalid.getMessage());}
        if(!(value instanceof Map<?,?> locales))throw new IOException("translations must be an object");
        var result=new LinkedHashMap<String,Map<String,String>>();
        for(var locale:locales.entrySet()){
            String name=(String)locale.getKey();String at="translations."+name;
            if(!LOCALES.contains(name))throw new IOException("translations use en, zh, ja, es, pt, nb or sv");
            if(!(locale.getValue() instanceof Map<?,?> fields))throw new IOException(at+": a locale's translations must be an object");
            var clean=new LinkedHashMap<String,String>();
            for(var field:fields.entrySet()){
                String kind=(String)field.getKey();String where=at+"."+kind;
                if(!kind.equals("name")&&!kind.equals("summary")&&!kind.equals("description"))
                    throw new IOException(at+": translations accept only name, summary and description");
                if(!(field.getValue() instanceof String text))throw new IOException(where+": a translation must be text");
                try{clean.put(kind,kind.equals("description")?longText(text):shortText(text));}
                catch(IOException invalid){throw new IOException(where+": "+invalid.getMessage());}
            }
            if(!clean.isEmpty())result.put(name,Collections.unmodifiableMap(clean));
        }
        return Collections.unmodifiableMap(result);
    }
    static String escaped(String text){
        var out=new StringBuilder();
        text.codePoints().forEach(c->{
            if(c=='\\')out.append("\\\\");
            else if(hidden(c))out.append("\\u{").append(Integer.toHexString(c).toUpperCase(Locale.ROOT)).append('}');
            else out.appendCodePoint(c);
        });
        return out.toString();
    }
}
