package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Native CAL-1938 retirement marker, restricted to exact-hash ordinary saver journals. */
final class RescueRetirement {
    private static final String NAME="retiring.bin",PART=NAME+".part",MAGIC="calcite-rescue-retiring\n";
    private static final int LIMIT=1<<20;
    private record Identity(long size,String sha) {}
    private record Retiring(String to,Map<String,Identity> journals) {}
    private record Move(Path from,Path to,Identity identity,boolean duplicate) {}

    private RescueRetirement() {}

    static void resume(Path rescue,String level,FileLock lease)throws IOException {
        held(lease);
        clearPart(rescue.resolve(PART));
        Path marker=rescue.resolve(NAME);
        if(attributes(marker)!=null){
            try(var files=Files.newDirectoryStream(rescue)){
                for(var file:files)if(file.getFileName().toString().matches("recovering-[0-9a-fA-F]{32}"))
                    throw new IOException("conflicting active recovery and retirement marks");
            }
            finish(rescue,level,marker);
        }
    }

    /** The owner has already read back and synced every journaled record. */
    static void retire(Path rescue,String level,FileLock lease,Map<String,byte[]> journals)throws IOException {
        mark(rescue,level,lease,journals);
        if(finish(rescue,level,rescue.resolve(NAME)))
            throw new IOException("journal changed during retirement; retry before the world starts");
    }

    /** No source journal may be removed until this intent is durable. */
    static void mark(Path rescue,String level,FileLock lease,Map<String,byte[]> journals)throws IOException {
        held(lease);
        if(journals.isEmpty())throw new IOException("cannot retire an empty journal set");
        String hex=HexFormat.of().formatHex(level.getBytes(StandardCharsets.UTF_8));
        var text=new StringBuilder(MAGIC).append("format=1\nlevel=").append(hex)
                .append("\nto=-\ncount=").append(journals.size()).append('\n');
        var names=new ArrayList<>(journals.keySet());
        var ordinals=new HashSet<Long>();
        for(String name:names)if(!ordinals.add(ordinal(name)))throw new IOException("duplicate retirement ordinal");
        names.sort((a,b)->Long.compareUnsigned(number(a),number(b)));
        for(String name:names){
            var bytes=journals.get(name);
            text.append("journal=").append(bytes.length).append(' ').append(SavedWorldWritePlan.digest(bytes))
                    .append(' ').append(name).append('\n');
        }
        byte[] bytes=text.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>LIMIT||journals.size()>1024)throw new IOException("retiring marker exceeds bounds");
        Path marker=rescue.resolve(NAME),part=rescue.resolve(PART);
        if(attributes(marker)!=null)throw new IOException("a journal retirement is already pending");
        Files.write(part,bytes,StandardOpenOption.CREATE_NEW);
        try(var output=FileChannel.open(part,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){output.force(true);}
        Files.move(part,marker,StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(rescue);
    }

    /** Returns whether a named source was a newer/changed journal, which must not be retired. */
    private static boolean finish(Path rescue,String level,Path marker)throws IOException {
        var record=parse(marker,level);
        Path archive=record.to==null?null:rescue.resolve(record.to);
        var dir=archive==null?null:attributes(archive);
        if(dir!=null&&!dir.isDirectory())throw new IOException("unsafe retirement archive: "+archive);
        var moves=new ArrayList<Move>();
        boolean changed=false;
        // All entries checked before the first retirement, including destination collisions.
        for(var row:record.journals.entrySet()){
            Path source=rescue.resolve(row.getKey()),target=archive==null?null:archive.resolve(row.getKey());
            var from=attributes(source);
            var to=target==null||dir==null?null:attributes(target);
            if(from!=null&&!from.isRegularFile())throw new IOException("unsafe retirement source: "+source);
            if(to!=null&&!to.isRegularFile())throw new IOException("unsafe retirement destination: "+target);
            if(from!=null&&!matches(source,row.getValue())){
                changed=true;
                continue;
            }
            if(to!=null&&!matches(target,row.getValue()))throw new IOException("retirement archive already contains other bytes: "+target);
            if(from!=null)moves.add(new Move(source,target,row.getValue(),to!=null));
            else if(to!=null)force(target);
        }
        if(archive!=null&&dir==null){
            Files.createDirectory(archive);
            RescueFilesystem.syncDirectory(rescue);
        }
        for(var move:moves){
            if(!matches(move.from,move.identity)){changed=true;continue;}
            if(move.to==null)Files.delete(move.from);
            else if(move.duplicate){
                if(!matches(move.to,move.identity))throw new IOException("retirement destination changed: "+move.to);
                force(move.to);
                RescueFilesystem.syncDirectory(archive);
                Files.delete(move.from);
            }else{
                if(attributes(move.to)!=null)throw new IOException("retirement destination appeared: "+move.to);
                Files.move(move.from,move.to,StandardCopyOption.ATOMIC_MOVE);
                RescueFilesystem.syncDirectory(archive);
            }
            RescueFilesystem.syncDirectory(rescue);
        }
        // Once its journals are durable in their new directory (or gone), retire the marker itself.
        Path part=(archive==null?rescue:archive).resolve(PART);
        clearPart(part);
        Files.move(marker,part,StandardCopyOption.ATOMIC_MOVE);
        if(archive!=null)RescueFilesystem.syncDirectory(archive);
        RescueFilesystem.syncDirectory(rescue);
        clearPart(part);
        return changed;
    }

    private static Retiring parse(Path marker,String level)throws IOException {
        var attrs=attributes(marker);
        if(attrs==null||!attrs.isRegularFile()||attrs.size()>LIMIT)throw new IOException("unsafe retiring marker");
        String text;
        try(var in=Files.newInputStream(marker,NOFOLLOW_LINKS)){
            text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(AnvilCompression.readBounded(in,LIMIT))).toString();
        }
        if(!text.startsWith(MAGIC)||!text.endsWith("\n"))throw new IOException("invalid retiring marker");
        var fields=new LinkedHashMap<String,String>();
        var journals=new LinkedHashMap<String,Identity>();
        var ordinals=new HashSet<Long>();
        for(String line:text.substring(MAGIC.length()).split("\n")){
            int eq=line.indexOf('=');
            if(eq<=0)throw new IOException("invalid retiring marker field");
            String key=line.substring(0,eq),value=line.substring(eq+1);
            switch(key){
                case "format","level","to","count" -> {
                    if(fields.putIfAbsent(key,value)!=null)throw new IOException("duplicate retiring field: "+key);
                }
                case "journal" -> {
                    var parts=value.split(" ",-1);
                    if(parts.length!=3||!parts[0].matches("[0-9]{1,19}")||!parts[1].matches("[0-9a-f]{64}")
                            ||!ordinals.add(ordinal(parts[2])))throw new IOException("unsupported retiring journal identity");
                    try{
                        long size=Long.parseLong(parts[0]);
                        if(journals.putIfAbsent(parts[2],new Identity(size,parts[1]))!=null)
                            throw new IOException("duplicate retiring journal");
                    }catch(NumberFormatException bad){throw new IOException("invalid retiring journal size",bad);}
                }
                default -> throw new IOException("unknown retiring field: "+key);
            }
        }
        String hex=HexFormat.of().formatHex(level.getBytes(StandardCharsets.UTF_8)),to=fields.get("to");
        if(!"1".equals(fields.get("format"))||!hex.equals(fields.get("level"))
                ||!Integer.toString(journals.size()).equals(fields.get("count"))||journals.isEmpty()||journals.size()>1024)
            throw new IOException("retiring marker count, format or level mismatch");
        if(to==null||(!to.equals("-")&&!to.matches("(applied|refused)-[A-Za-z0-9_.-]{1,196}")))
            throw new IOException("unsafe retirement archive name");
        return new Retiring(to.equals("-")?null:to,journals);
    }

    private static long ordinal(String name)throws IOException {
        if(!name.matches("journal-[0-9]+\\.bin"))throw new IOException("unsupported retirement journal: "+name);
        try {return number(name);}
        catch(NumberFormatException bad){throw new IOException("invalid retirement ordinal",bad);}
    }
    private static long number(String name){return Long.parseUnsignedLong(name.substring(8,name.length()-4));}

    private static boolean matches(Path path,Identity expected)throws IOException {
        var attrs=attributes(path);
        if(attrs==null)return false;
        if(!attrs.isRegularFile())throw new IOException("unsafe retirement path: "+path);
        if(attrs.size()!=expected.size)return false;
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var digest=MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[65536];long size=0;
            for(int n;(n=in.read(buffer))>=0;){
                if(n==0)continue;
                size+=n;
                if(size>expected.size)return false;
                digest.update(buffer,0,n);
            }
            return size==expected.size&&HexFormat.of().formatHex(digest.digest()).equals(expected.sha);
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static void clearPart(Path path)throws IOException {
        var attrs=attributes(path);
        if(attrs==null)return;
        if(!attrs.isRegularFile())throw new IOException("unsafe retiring part: "+path);
        Files.delete(path);
        RescueFilesystem.syncDirectory(path.getParent());
    }

    private static void force(Path path)throws IOException {
        try(var file=FileChannel.open(path,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){file.force(true);}
    }

    private static BasicFileAttributes attributes(Path path)throws IOException {
        try{return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return null;}
    }

    private static void held(FileLock lease)throws IOException{
        if(!lease.isValid()||lease.isShared())throw new IOException("retirement requires an exclusive world lease");
    }
}
