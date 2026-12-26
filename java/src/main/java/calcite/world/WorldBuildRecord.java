package calcite.world;

// Passive subset of the MIT Calcite server/build_record.calx (CAL-3272).
// No updater, installer, or executable-selection behavior.
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class WorldBuildRecord {
    static final String WORLD_FILE="data/calcite/last_build.txt";
    static final String RESOURCE="/META-INF/calcite-build.txt";
    private static final int MAX=256;
    private static final Pattern RELEASE=Pattern.compile("v(?:0|[1-9][0-9]{0,3})(?:\\.(?:0|[1-9][0-9]{0,3})){2}");
    private static final String VERSION="[0-9]+(?:\\.[0-9]+){1,2}",DATE="[0-9]{4}-[0-9]{2}-[0-9]{2}(?:\\.[0-9]+)?";
    private static final Pattern NIGHTLY=Pattern.compile("(?:nightly-(?:"+DATE+"|"+VERSION+")|"+VERSION+"-"+DATE+")");
    // Native std.time Timestamp.parse_iso: optional time fields, milliseconds
    // truncated, UTC or an offset up to 23:59 (not Java ZoneOffset's 18-hour cap).
    private static final Pattern ISO=Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})(?:[Tt ]([0-9]{2})(?::([0-9]{2})(?::([0-9]{2})(?:[.,]([0-9]+))?)?)?)?([Zz]|([+-])([0-9]{2})(?::?([0-9]{2}))?)");
    private WorldBuildRecord(){}
    record Identity(String tag,String base,String commit){}
    static boolean tag(String tag){return tag.equals("nightly")||RELEASE.matcher(tag).matches()||NIGHTLY.matcher(tag).matches();}
    private static boolean release(String tag){return RELEASE.matcher(tag).matches();}
    private static int number(String s){return s==null?0:Integer.parseInt(s);}
    private static Long millis(String text){
        try{
            var m=ISO.matcher(text);if(!m.matches())return null;
            var date=LocalDate.of(number(m.group(1)),number(m.group(2)),number(m.group(3)));
            int hour=number(m.group(4)),minute=number(m.group(5)),second=number(m.group(6));
            if(hour>23||minute>59||second>59)return null;
            String fraction=m.group(7);int ms=fraction==null?0:Integer.parseInt((fraction+"000").substring(0,3));
            int h=number(m.group(10)),min=number(m.group(11));
            if(h>23||min>59)return null;
            int offset=(h*3600+min*60)*("-".equals(m.group(9))?-1:1);
            return date.toEpochDay()*86400000L+hour*3600000L+minute*60000L+second*1000L+ms-offset*1000L;
        }catch(DateTimeException|NumberFormatException invalid){return null;}
    }
    static boolean ahead(String tag,String base,String other,String otherBase){
        if(release(tag)&&release(other)){
            String[] x=tag.substring(1).split("\\."),y=other.substring(1).split("\\.");
            for(int i=0;i<3;i++){int c=Integer.compare(number(x[i]),number(y[i]));if(c!=0)return c>0;}
            return false;
        }
        Long a=millis(base),b=millis(otherBase);return a==null||b==null||a>b;
    }
    private static String text(InputStream stream)throws IOException {
        byte[] data=stream.readNBytes(MAX+1);if(data.length>MAX)return null;
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    }
    private static List<String> lines(String text){
        // Native lines recognizes LF, CRLF and lone CR and ignores a final separator.
        return text.lines().toList();
    }
    static Optional<Identity> identity(InputStream stream)throws IOException{
        if(stream==null)return Optional.empty();
        String text=text(stream);if(text==null)return Optional.empty();
        var l=lines(text);
        if(l.size()!=3||!tag(l.get(0))||millis(l.get(1))==null||!l.get(2).matches("[0-9a-f]{40}|[0-9a-f]{64}"))
            return Optional.empty();
        return Optional.of(new Identity(l.get(0),l.get(1),l.get(2)));
    }
    private static String small(Path file){
        try{
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>MAX)return null;
            try(var stream=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){return text(stream);}
        }catch(IOException|RuntimeException unavailable){return null;}
    }
    // Never traverse an unexpected symlink for this passive metadata file.
    private static boolean ensureDirectory(Path dir)throws IOException{
        if(!Files.exists(dir,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(dir);
        return Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS);
    }
    static Optional<String> note(Path world,Identity build){
        Path file=world.resolve(WORLD_FILE);
        for(Path dir:List.of(world.resolve("data"),file.getParent()))
            if(Files.exists(dir,LinkOption.NOFOLLOW_LINKS)&&!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))
                return Optional.empty();
        String previous=small(file),newer=null;
        if(previous!=null){
            var l=lines(previous);
            if(l.size()==2&&tag(l.get(0))&&!l.get(1).isEmpty()&&!l.get(0).equals(build.tag())
                    &&ahead(l.get(0),l.get(1),build.tag(),build.base()))newer=l.get(0);
        }
        String data=build.tag()+"\n"+build.base()+"\n";
        try{
            if(!data.equals(previous)&&ensureDirectory(world.resolve("data"))&&ensureDirectory(file.getParent())
                    &&(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)||Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)))
                Files.writeString(file,data,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        }catch(IOException|RuntimeException unavailable){/* best effort; must not hold startup */}
        return Optional.ofNullable(newer);
    }
    private static String name(String tag){return release(tag)?"Calcite "+tag.substring(1):tag;}
    static String warning(String newer,String current){
        return name(newer)+" last opened this world, and it's newer than "+name(current)+", which runs now. Something it saved may be read wrong or lost. If you didn't mean to go back, stop the server and install the newer build again.";
    }
    static Optional<Identity> runningIdentity(){
        // Read only the stamp in the JAR containing this implementation. An
        // unrelated resource on a dev classpath is not that build's identity.
        try{
            var source=WorldBuildRecord.class.getProtectionDomain().getCodeSource();
            if(source==null)return Optional.empty();
            var jar=Path.of(source.getLocation().toURI());
            if(!Files.isRegularFile(jar))return Optional.empty();
            try(var archive=new java.util.jar.JarFile(jar.toFile())){
                var entry=archive.getJarEntry(RESOURCE.substring(1));if(entry==null)return Optional.empty();
                try(var stream=archive.getInputStream(entry)){return identity(stream);}
            }
        }catch(IOException|java.net.URISyntaxException|RuntimeException unavailable){return Optional.empty();}
    }
    public static void noteRunning(Path world,Consumer<String> warn){
        try{runningIdentity().ifPresent(build->note(world,build).ifPresent(newer->warn.accept(warning(newer,build.tag()))));}
        catch(RuntimeException unavailable){/* an unstamped or unreadable build never blocks startup */}
    }
}
