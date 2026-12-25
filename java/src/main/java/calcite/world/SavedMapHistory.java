package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Map-only historical datafix input and advisory journal discovery from native render/{world,command}.calx. */
public final class SavedMapHistory {
    private static final byte[] MAGIC="calcite-rescue\n".getBytes(StandardCharsets.US_ASCII);
    private SavedMapHistory(){}
    static ChunkNbtDocument upgrade(ChunkNbtDocument doc,int version,String dimension){return upgrade(doc,version,dimension,false);}
    static ChunkNbtDocument upgrade(ChunkNbtDocument doc,int version,String dimension,boolean structures){
        var out=only(doc.tag(),"DataVersion","Level","xPos","zPos","Status","status","sections","below_zero_retrogen","retrogen");
        if(structures&&doc.tag().children().containsKey("structures"))out.put("structures",doc.tag().children().get("structures"));
        if(out.get("Level") instanceof CompoundTag original){
            var level=only(original,"xPos","zPos","Status","Sections","Biomes","TerrainPopulated","LightPopulated","convertedFromAlphaFormat","TileEntities");
            if(structures&&original.children().containsKey("Structures"))level.put("Structures",original.children().get("Structures"));
            Tag entities=level.remove("TileEntities");
            if(version<=1451&&entities instanceof ListTag list){
                if(list.elements().size()>65536)throw invalid("historical tile entities");
                level.put("TileEntities",eachOnly(list,"id","x","y","z","note","powered","color","Item","Data","SkullType","Rot","Base"));
            }
            if(level.containsKey("Sections"))level.put("Sections",sections(level.get("Sections"),version<=1451?16:256));
            out.put("Level",new CompoundTag(level));
        }
        if(out.containsKey("sections"))out.put("sections",sections(out.get("sections"),256));
        // The shared chunk fix includes typed palette names, old beds and block-entity-derived states.
        // It retains DataVersion and does not request regeneration from a live world generator.
        var trimmed=doc.withTag(new CompoundTag(out));
        return trimmed.historicalChunkWithItemsThrough(ChunkNbtDocument.DATA_VERSION_26_4_1,dimension,null).document();
    }
    private static IllegalArgumentException invalid(String what){return new IllegalArgumentException("invalid map "+what);}
    private static Map<String,Tag> only(CompoundTag tag,String... keys){
        var out=new LinkedHashMap<String,Tag>();
        for(String key:keys){Tag value=tag.children().get(key);if(value!=null)out.put(key,value);}
        return out;
    }
    private static ListTag eachOnly(ListTag list,String... keys){
        var out=new ArrayList<Tag>(list.elements().size());
        for(Tag item:list.elements())out.add(item instanceof CompoundTag section?new CompoundTag(only(section,keys)):item);
        return new ListTag(list.elementType(),out);
    }
    private static final Map<String,Integer> LEGACY_LIMITS=Map.of("Palette",4096,"BlockStates",1024,"Blocks",4096,"Data",4096,"Add",4096);
    private static ListTag sections(Tag value,int max){
        if(!(value instanceof ListTag list)||list.elements().size()>max)throw invalid("historical sections");
        for(Tag item:list.elements()){
            if(!(item instanceof CompoundTag section))throw invalid("historical section");
            for(var limit:LEGACY_LIMITS.entrySet()){
                Tag field=section.children().get(limit.getKey());
                if(field==null)continue;
                int length=switch(field){
                    case ListTag v->v.elements().size();case LongArrayTag v->v.value().length;case ByteArrayTag v->v.value().length;
                    default->throw invalid("historical "+limit.getKey());
                };
                if(length>limit.getValue())throw invalid("historical "+limit.getKey()+" size");
            }
        }
        return eachOnly(list,"Y","Palette","BlockStates","Blocks","Data","Add","block_states","biomes","noise_biomes");
    }

    /** Warning only, no journal checksum, record payload or replay. Inspect absolute and real paths as native does. */
    public static boolean hasJournalChunk(Path world,Path region){
        String inside=world.relativize(region).toString().replace('\\','/');
        var lead=(inside+"/c.").getBytes(StandardCharsets.UTF_8);
        Path absolute=world.toAbsolutePath().normalize();
        Set<Path> worlds=new LinkedHashSet<>();worlds.add(absolute);
        try{worlds.add(world.toRealPath());}catch(IOException ignored){}
        for(Path below:worlds){
            String level="";
            while(below.getParent()!=null){
                level=below.getFileName()+(level.isEmpty()?"":"/"+level);
                below=below.getParent();
                if(journalsHaveChunk(rescue(below,level),lead))return true;
            }
        }
        return false;
    }
    private static Path rescue(Path universe,String level){
        boolean hashed=level.isEmpty()||level.endsWith(".")||level.endsWith(" ")||
                level.codePoints().anyMatch(c->c<32||"/\\<>:\"|?*".indexOf(c)>=0);
        if(!hashed)return universe.resolve("rescue").resolve(level);
        try{
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(level.getBytes(StandardCharsets.UTF_8)));
            return universe.resolve("rescue-paths").resolve(hash);
        }catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static boolean journalsHaveChunk(Path folder,byte[] lead){
        try(var paths=Files.newDirectoryStream(folder,p->{
            String name=p.getFileName().toString();
            return name.endsWith(".bin")&&(name.startsWith("journal")||name.startsWith("entities-"))&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS);
        })){
            for(Path path:paths){
                try(var in=FileChannel.open(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
                    if(hasKey(in,lead))return true;
                }catch(IOException ignored){}
            }
        }catch(IOException ignored){}
        return false;
    }
    private static boolean read(FileChannel in,ByteBuffer buffer,long at)throws IOException{
        buffer.clear();
        while(buffer.hasRemaining()){
            int n=in.read(buffer,at);
            if(n<=0)return false;
            at+=n;
        }
        buffer.flip();return true;
    }
    private static boolean hasKey(FileChannel in,byte[] lead)throws IOException{
        var magic=ByteBuffer.allocate(MAGIC.length);
        if(!read(in,magic,0)||!Arrays.equals(magic.array(),MAGIC))return false;
        ByteBuffer head=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer record=ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer length=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer prefix=ByteBuffer.allocate(lead.length);
        long at=MAGIC.length;
        while(read(in,head,at)){
            long body=Integer.toUnsignedLong(head.getInt(0));
            if(body<20)return false;
            long end=at+8+body,count=Integer.toUnsignedLong(head.getInt(24));
            at+=28;
            if(count>(end-at)/15)return false;
            for(long i=0;i<count;i++){
                if(end-at<15||!read(in,record,at))return false;
                int size=Short.toUnsignedInt(record.getShort(9));
                if(end-at<15+size||!read(in,length,at+11+size))return false;
                long payload=Integer.toUnsignedLong(length.getInt(0));
                // A matching key is enough to warn even while its payload is being appended.
                if(size>=lead.length&&read(in,prefix,at+11)&&Arrays.equals(prefix.array(),lead))return true;
                at+=15+size+payload;
                if(at>end)return false;
            }
            if(at!=end)return false;
        }
        return false;
    }
}
