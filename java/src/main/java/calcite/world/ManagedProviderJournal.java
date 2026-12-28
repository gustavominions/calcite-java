package calcite.world;

import calcite.plugin.CalciteV1StorageSections.Value;
import calcite.plugin.CalciteV1StorageSession.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One bounded native shared-provider rescue batch. The actual named file is synced before
 * lending any v1 Save/Delete. A failed provider call leaves the complete batch for cold retry. */
final class ManagedProviderJournal implements AutoCloseable {
    static final int MAX_ROWS=512,MAX_PAYLOAD=32<<20,MAX_FILE=MAX_PAYLOAD+(1<<20);
    private static final String NAME="journal-1.bin";
    private static final byte KIND_PROVIDER=5;
    record Mutation(Key key,Optional<Revision> base,Revision next,Optional<Value> nbt) {
        Mutation {Objects.requireNonNull(key);Objects.requireNonNull(base);Objects.requireNonNull(next);Objects.requireNonNull(nbt);}
        Write write(){return new Write(key,Optional.of(new Fence(base,next)),nbt,Optional.empty());}
    }
    private record Row(Mutation mutation,int offset,int length){}
    private final Path file;
    private final Object identity;
    private final FileChannel channel;
    private final byte[] original;
    private final List<Mutation> rows;
    private final Map<Key,Row> index;
    private boolean closed;
    private ManagedProviderJournal(Path file,byte[] original,List<Mutation> rows)throws IOException{
        this.file=file;this.original=original;this.rows=List.copyOf(rows);
        var indexed=new LinkedHashMap<Key,Row>();
        // Row lengths depend on the canonical spatial path. Derive them from the checked frame.
        var in=ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
        int at=headerLength(original)+8+20;
        for(var mutation:rows){
            int key=Short.toUnsignedInt(in.getShort(at+9));int payload=in.getInt(at+11+key);int size=15+key+payload;
            indexed.put(mutation.key,new Row(mutation,at,size));at+=size;
        }
        if(at!=original.length)throw new IOException("provider journal row framing changed");index=Map.copyOf(indexed);
        identity=fileIdentity(file);channel=FileChannel.open(file,StandardOpenOption.READ,NOFOLLOW_LINKS);
        boolean accepted=false;try{verifyAll();accepted=true;}finally{if(!accepted)channel.close();}
    }
    private static int headerLength(byte[] original)throws IOException{
        byte[] magic="calcite-rescue\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if(original.length<magic.length+8)throw new IOException("short provider journal");
        int size=ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN).getInt(magic.length);
        if(size<20||size>4096||magic.length+8+size>original.length)throw new IOException("invalid provider journal header size");
        return magic.length+8+size;
    }
    private static Object fileIdentity(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.fileKey()==null)throw new IOException("provider journal requires an identified real file");
        return attrs.fileKey();
    }
    private static String key(String dimension,Key key){
        String leaf=switch(key.kind()){case CHUNK->"region";case ENTITIES->"entities";case POI->"poi";};
        return RescueJournalPlan.terrainKey("dimensions/"+dimension.replace(':','/')+"/"+leaf,
                new ChunkPos(key.position().x(),key.position().z()));
    }
    private static Key parseKey(String dimension,String key)throws IOException{
        String prefix="dimensions/"+dimension.replace(':','/')+"/";
        if(!key.startsWith(prefix))throw new IOException("provider journal names another realm");
        String[] parts=key.substring(prefix.length()).split("/",-1);
        if(parts.length!=2)throw new IOException("invalid provider spatial key");
        var kind=switch(parts[0]){case "region"->Kind.CHUNK;case "entities"->Kind.ENTITIES;case "poi"->Kind.POI;default->throw new IOException("unknown provider store kind");};
        var coords=parts[1].split("\\.",-1);
        try{
            if(coords.length!=4||!coords[0].equals("c")||!coords[3].equals("chunk"))throw new IllegalArgumentException();
            var result=new Key(kind,new Position(Integer.parseInt(coords[1]),Integer.parseInt(coords[2])));
            if(!key(dimension,result).equals(key))throw new IllegalArgumentException();
            return result;
        }catch(IllegalArgumentException bad){throw new IOException("invalid provider spatial key",bad);}
    }
    private static byte[] bytes(String world,Mutation row){
        byte[] body=row.nbt.map(Value::bytes).orElseGet(()->new byte[0]);
        var out=ByteBuffer.allocate(32+1+(row.base.isPresent()?16:0)+16+body.length);
        out.put(world.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put((byte)(row.base.isPresent()?1:0));
        row.base.ifPresent(value->out.put(value.bytes()));out.put(row.next.bytes()).put(body);return out.array();
    }
    private static Mutation mutation(String world,String dimension,RescueJournalFrames.Record record)throws IOException{
        byte[] payload=record.payload();int fixed=32+1+16;
        if(record.kind()!=KIND_PROVIDER||payload.length<fixed||!Arrays.equals(Arrays.copyOf(payload,32),world.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
            throw new IOException("provider journal pin/kind mismatch");
        var in=ByteBuffer.wrap(payload);in.position(32);int flag=Byte.toUnsignedInt(in.get());
        if(flag>1||in.remaining()<(flag==1?32:16))throw new IOException("invalid provider revision header");
        Optional<Revision> base=Optional.empty();if(flag==1){byte[] before=new byte[16];in.get(before);base=Optional.of(new Revision(before));}
        byte[] after=new byte[16];in.get(after);Revision next=new Revision(after);
        if(base.filter(next::equals).isPresent())throw new IOException("provider revision did not advance");
        byte[] body=new byte[in.remaining()];in.get(body);
        return new Mutation(parseKey(dimension,record.key()),base,next,body.length==0?Optional.empty():Optional.of(new Value(body)));
    }
    private static byte[] encode(RescueJournalFrames.Header header,long tick,String world,String dimension,List<Mutation> rows)throws IOException{
        var records=new ArrayList<RescueJournalFrames.Record>(rows.size());long total=0;var keys=new HashSet<Key>();
        for(var row:rows){
            if(!keys.add(row.key)||row.base.filter(row.next::equals).isPresent())throw new IOException("duplicate provider mutation or revision");
            total+=row.nbt.map(v->v.bytes().length).orElse(0);if(total>MAX_PAYLOAD)throw new IOException("provider rescue batch exceeds 32 MiB");
            ManagedProviderRealm.validatePayload(row.key,row.nbt);records.add(new RescueJournalFrames.Record(KIND_PROVIDER,tick,key(dimension,row.key),bytes(world,row)));
        }
        if(records.isEmpty()||records.size()>MAX_ROWS)throw new IOException("invalid provider rescue batch count");
        byte[] first=RescueJournalFrames.fileStart(header),frame=RescueJournalFrames.frame(new RescueJournalFrames.Batch(1,tick,records));
        if((long)first.length+frame.length>MAX_FILE)throw new IOException("provider rescue frame too large");
        return ByteBuffer.allocate(first.length+frame.length).put(first).put(frame).array();
    }
    static ManagedProviderJournal publish(Path directory,String level,String levelHash,long tick,String world,String dimension,
                                          List<Mutation> rows)throws IOException{
        if(level.indexOf('\n')>=0||level.indexOf('\r')>=0)throw new IOException("invalid provider rescue level");
        var header=new RescueJournalFrames.Header(level,MinecraftProtocol.DATA_VERSION,UUID.randomUUID().toString().replace("-",""),levelHash,System.currentTimeMillis());
        byte[] data=encode(header,tick,world,dimension,rows);
        try(var paths=Files.list(directory)){if(paths.findAny().isPresent())throw new IOException("provider rescue directory already holds work");}
        Path temporary=Files.createTempFile(directory,".provider-",".tmp"),target=directory.resolve(NAME);
        try{
            try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                var pending=ByteBuffer.wrap(data);while(pending.hasRemaining())if(channel.write(pending)<=0)throw new IOException("provider journal write stalled");channel.force(true);
            }
            Files.createLink(target,temporary);Files.delete(temporary);RescueFilesystem.syncDirectory(directory);
            return new ManagedProviderJournal(target,data,rows);
        }finally{Files.deleteIfExists(temporary);}
    }
    static ManagedProviderJournal recover(Path directory,String level,String levelHash,String world,String dimension)throws IOException{
        Path target=directory.resolve(NAME);List<Path> paths;try(var files=Files.list(directory)){paths=files.toList();}
        if(!paths.equals(List.of(target)))throw new IOException("managed provider recovery requires its one exact shared journal");
        if(!Files.isRegularFile(target,NOFOLLOW_LINKS)||Files.size(target)>MAX_FILE)throw new IOException("invalid provider rescue journal");
        byte[] data;try(var in=Files.newInputStream(target,NOFOLLOW_LINKS)){data=in.readNBytes(MAX_FILE+1);}
        if(data.length>MAX_FILE)throw new IOException("provider rescue journal too large");
        var read=RescueJournalFrames.read(data);var header=read.header();
        if(read.problem()!=null||read.torn()!=0||header==null||read.batches().size()!=1||!header.level().equals(level)
                ||!header.levelHash().equals(levelHash)||header.dataVersion()!=MinecraftProtocol.DATA_VERSION
                ||!header.id().matches("[0-9a-f]{32}"))throw new IOException("provider rescue header or complete frame mismatch");
        var batch=read.batches().getFirst();if(batch.sequence()!=1||batch.records().size()>MAX_ROWS)throw new IOException("invalid provider rescue sequence");
        var rows=new ArrayList<Mutation>();for(var record:batch.records()){
            if(record.tick()!=batch.tick())throw new IOException("provider rescue tick mismatch");rows.add(mutation(world,dimension,record));
        }
        if(!Arrays.equals(data,encode(header,batch.tick(),world,dimension,rows)))throw new IOException("provider rescue frame is not canonical or has foreign records");
        return new ManagedProviderJournal(target,data,rows);
    }
    List<Mutation> rows(){return rows;}
    void verifyName()throws IOException{
        if(closed||!Objects.equals(identity,fileIdentity(file))||channel.size()!=original.length)throw new IOException("provider rescue journal identity changed");
        try(var files=Files.list(file.getParent())){if(!files.toList().equals(List.of(file)))throw new IOException("provider rescue directory changed");}
    }
    private void verifyBytes(int start,int length)throws IOException{
        ByteBuffer scratch=ByteBuffer.allocate(Math.min(length,65536));int offset=start,end=start+length;
        while(offset<end){scratch.clear();scratch.limit(Math.min(scratch.capacity(),end-offset));int n=channel.read(scratch,offset);
            if(n<=0||!Arrays.equals(scratch.array(),0,n,original,offset,offset+n))throw new IOException("provider rescue bytes changed");offset+=n;}
    }
    void verifyAll()throws IOException{verifyName();verifyBytes(0,original.length);}
    void require(Write write)throws IOException{
        verifyName();var row=index.get(write.key());
        if(row==null||!row.mutation.write().equals(write))throw new IOException("provider write not lent by current durable journal");
        verifyBytes(0,headerLength(original)+28);verifyBytes(row.offset,row.length);
    }
    void retire()throws IOException{
        verifyAll();close();
        if(!Objects.equals(identity,fileIdentity(file)))throw new IOException("provider rescue journal replaced before retirement");
        Files.delete(file);RescueFilesystem.syncDirectory(file.getParent());
    }
    @Override public void close()throws IOException{if(!closed){closed=true;channel.close();}}
}
