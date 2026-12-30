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
    private record Frame(int offset,byte[] bytes,List<Mutation> mutations){}
    private record Row(Mutation mutation,Frame frame,int offset,int length){}
    private final Path file;
    private final Object identity;
    private final FileChannel channel;
    private final byte[] header;
    private final ArrayList<Frame> frames=new ArrayList<>();
    private final ArrayList<Mutation> rows=new ArrayList<>();
    private final Map<Key,Row> index=new HashMap<>();
    private final boolean writable;
    private byte[] tail=new byte[0];
    private int length;
    private long payloadBytes;
    private boolean closed,uncertain;
    private ManagedProviderJournal(Path file,byte[] header,List<Frame> initial,byte[] tail,boolean writable)throws IOException{
        this.file=file;this.header=header;this.length=header.length;this.writable=writable;
        for(var frame:initial)admit(frame);
        this.tail=tail;length=Math.addExact(length,tail.length);
        identity=fileIdentity(file);channel=writable?FileChannel.open(file,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS):
                FileChannel.open(file,StandardOpenOption.READ,NOFOLLOW_LINKS);
        boolean accepted=false;try{verifyAll();accepted=true;}finally{if(!accepted)channel.close();}
    }
    private void admit(Frame frame)throws IOException{
        if(frame.offset!=length||frames.size()>=MAX_ROWS||rows.size()+frame.mutations.size()>MAX_ROWS)throw new IOException("provider rescue frame ordinal or count changed");
        var in=ByteBuffer.wrap(frame.bytes).order(ByteOrder.LITTLE_ENDIAN);int at=8+20;
        for(var mutation:frame.mutations){
            int key=Short.toUnsignedInt(in.getShort(at+9));int payload=in.getInt(at+11+key);int size=15+key+payload;
            if(index.putIfAbsent(mutation.key,new Row(mutation,frame,at,size))!=null)throw new IOException("duplicate provider mutation across frames");
            payloadBytes+=mutation.nbt.map(v->v.bytes().length).orElse(0);rows.add(mutation);at+=size;
        }
        if(at!=frame.bytes.length||payloadBytes>MAX_PAYLOAD)throw new IOException("provider rescue frame body or payload bound changed");
        frames.add(frame);length=Math.addExact(length,frame.bytes.length);
        if(length>MAX_FILE)throw new IOException("provider rescue file too large");
    }
    private static Object fileIdentity(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.fileKey()==null)throw new IOException("provider journal requires an identified real file");
        return attrs.fileKey();
    }
    static String key(String dimension,Key key){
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
    private static byte[] encodeFrame(long sequence,long tick,String world,String dimension,List<Mutation> rows)throws IOException{
        var records=new ArrayList<RescueJournalFrames.Record>(rows.size());long total=0;var keys=new HashSet<Key>();
        for(var row:rows){
            if(!keys.add(row.key)||row.base.filter(row.next::equals).isPresent())throw new IOException("duplicate provider mutation or revision");
            total+=row.nbt.map(v->v.bytes().length).orElse(0);if(total>MAX_PAYLOAD)throw new IOException("provider rescue batch exceeds 32 MiB");
            ManagedProviderRealm.validatePayload(row.key,row.nbt);records.add(new RescueJournalFrames.Record(KIND_PROVIDER,tick,key(dimension,row.key),bytes(world,row)));
        }
        if(records.isEmpty()||records.size()>MAX_ROWS)throw new IOException("invalid provider rescue batch count");
        return RescueJournalFrames.frame(new RescueJournalFrames.Batch(sequence,tick,records));
    }
    private static void writeAt(FileChannel channel,byte[] bytes,long at)throws IOException{
        var pending=ByteBuffer.wrap(bytes);while(pending.hasRemaining()){
            int n=channel.write(pending,at);if(n<=0)throw new IOException("provider journal write stalled");at+=n;
        }
    }
    static ManagedProviderJournal publish(Path directory,String level,String levelHash,long tick,String world,String dimension,
                                          List<Mutation> rows)throws IOException{
        if(level.indexOf('\n')>=0||level.indexOf('\r')>=0)throw new IOException("invalid provider rescue level");
        var metadata=new RescueJournalFrames.Header(level,MinecraftProtocol.DATA_VERSION,UUID.randomUUID().toString().replace("-",""),levelHash,System.currentTimeMillis());
        byte[] header=RescueJournalFrames.fileStart(metadata),frame=encodeFrame(1,tick,world,dimension,rows);
        if((long)header.length+frame.length>MAX_FILE)throw new IOException("provider rescue file too large");
        try(var paths=Files.list(directory)){if(paths.findAny().isPresent())throw new IOException("provider rescue directory already holds work");}
        Path temporary=Files.createTempFile(directory,".provider-",".tmp"),target=directory.resolve(NAME);
        try{
            try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                writeAt(channel,header,0);writeAt(channel,frame,header.length);channel.force(true);
            }
            Files.createLink(target,temporary);Files.delete(temporary);RescueFilesystem.syncDirectory(directory);
            return new ManagedProviderJournal(target,header,List.of(new Frame(header.length,frame,List.copyOf(rows))),new byte[0],true);
        }finally{Files.deleteIfExists(temporary);}
    }
    /** Append exactly one fresh native CRC frame and fsync once, not once per record. The previous
     * frames remain on the same named descriptor. Uncertain appends fence all further writes. */
    void append(long tick,String world,String dimension,List<Mutation> fresh)throws IOException{
        verifyName();if(!writable||tail.length!=0||fresh.isEmpty()||rows.size()+fresh.size()>MAX_ROWS)throw new IOException("provider journal cannot append");
        long total=payloadBytes;for(var row:fresh){if(index.containsKey(row.key))throw new IOException("duplicate provider mutation across frames");
            total+=row.nbt.map(v->v.bytes().length).orElse(0);if(total>MAX_PAYLOAD)throw new IOException("provider journal exceeds 32 MiB");}
        byte[] frame=encodeFrame(frames.size()+1L,tick,world,dimension,fresh);
        if((long)length+frame.length>MAX_FILE)throw new IOException("provider rescue file too large");
        // Verify the header and most recent already durable frame before appending. Whole
        // completed frames are verified together before flush and again before retirement.
        verifyBytes(0,header,0,header.length);var previous=frames.getLast();verifyBytes(previous.offset,previous.bytes,0,previous.bytes.length);
        uncertain=true;writeAt(channel,frame,length);channel.force(true);admit(new Frame(length,frame,List.copyOf(fresh)));uncertain=false;
    }
    static ManagedProviderJournal recover(Path directory,String level,String levelHash,String world,String dimension)throws IOException{
        return recover(directory,level,levelHash,world,dimension,false);
    }
    /** A current leased saver may append only to a complete canonical journal, never a
     * recovered torn suffix. Ordinary recovery remains read-only. */
    static ManagedProviderJournal reopenForAppend(Path directory,String level,String levelHash,String world,String dimension)throws IOException{
        return recover(directory,level,levelHash,world,dimension,true);
    }
    private static ManagedProviderJournal recover(Path directory,String level,String levelHash,String world,String dimension,boolean append)throws IOException{
        Path target=directory.resolve(NAME);List<Path> paths;try(var files=Files.list(directory)){paths=files.toList();}
        if(!paths.equals(List.of(target)))throw new IOException("managed provider recovery requires its one exact shared journal");
        if(!Files.isRegularFile(target,NOFOLLOW_LINKS)||Files.size(target)>MAX_FILE)throw new IOException("invalid provider rescue journal");
        byte[] data;try(var in=Files.newInputStream(target,NOFOLLOW_LINKS)){data=in.readNBytes(MAX_FILE+1);}
        if(data.length>MAX_FILE)throw new IOException("provider rescue journal too large");
        var read=RescueJournalFrames.read(data);var metadata=read.header();
        if(read.problem()!=null||metadata==null||read.batches().isEmpty()||read.batches().size()>MAX_ROWS||!metadata.level().equals(level)
                ||!metadata.levelHash().equals(levelHash)||metadata.dataVersion()!=MinecraftProtocol.DATA_VERSION
                ||!metadata.id().matches("[0-9a-f]{32}"))throw new IOException("provider rescue header or complete frame mismatch");
        byte[] header=RescueJournalFrames.fileStart(metadata);int at=header.length;
        if(at>data.length||!Arrays.equals(header,0,at,data,0,at))throw new IOException("provider rescue header is not canonical");
        var frames=new ArrayList<Frame>();long sequence=1;
        for(var batch:read.batches()){
            if(batch.sequence()!=sequence||batch.records().size()>MAX_ROWS)throw new IOException("invalid provider rescue sequence");
            var rows=new ArrayList<Mutation>();for(var record:batch.records()){
                if(record.tick()!=batch.tick())throw new IOException("provider rescue tick mismatch");rows.add(mutation(world,dimension,record));
            }
            byte[] frame=encodeFrame(sequence++,batch.tick(),world,dimension,rows);
            if((long)at+frame.length>data.length||!Arrays.equals(frame,0,frame.length,data,at,at+frame.length))
                throw new IOException("provider rescue frame is not canonical or has foreign records");
            frames.add(new Frame(at,frame,List.copyOf(rows)));at+=frame.length;
        }
        byte[] tail=Arrays.copyOfRange(data,at,data.length);
        if(tail.length!=read.torn())throw new IOException("provider rescue tail mismatch");
        if(tail.length!=0){
            // Only a strict incomplete final append can follow at least one complete frame. A
            // full-sized CRC-damaged frame is not an interrupted append and stays refused.
            if(tail.length>=4){int announced=ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN).getInt();
                if(announced<20||announced>MAX_FILE||8L+announced<=tail.length)throw new IOException("provider rescue complete frame damaged");}
        }
        if(append&&tail.length!=0)throw new IOException("provider rescue append requires complete durable frames");
        return new ManagedProviderJournal(target,header,frames,tail,append);
    }
    List<Mutation> rows(){return List.copyOf(rows);}
    boolean contains(Key key){return index.containsKey(key);}
    int count(){return rows.size();}
    long payloadBytes(){return payloadBytes;}
    void verifyName()throws IOException{
        if(closed||uncertain||!Objects.equals(identity,fileIdentity(file))||channel.size()!=length)throw new IOException("provider rescue journal identity changed");
        try(var files=Files.list(file.getParent())){if(!files.toList().equals(List.of(file)))throw new IOException("provider rescue directory changed");}
    }
    private void verifyBytes(int absolute,byte[] expected,int start,int count)throws IOException{
        if(count==0)return;
        ByteBuffer scratch=ByteBuffer.allocate(Math.min(count,65536));int at=start,end=start+count;
        while(at<end){scratch.clear();scratch.limit(Math.min(scratch.capacity(),end-at));int n=channel.read(scratch,absolute+at-start);
            if(n<=0||!Arrays.equals(scratch.array(),0,n,expected,at,at+n))throw new IOException("provider rescue bytes changed");at+=n;}
    }
    void verifyAll()throws IOException{
        verifyName();verifyBytes(0,header,0,header.length);for(var frame:frames)verifyBytes(frame.offset,frame.bytes,0,frame.bytes.length);
        verifyBytes(length-tail.length,tail,0,tail.length);
    }
    void require(Write write)throws IOException{
        verifyName();var row=index.get(write.key());
        if(row==null||!row.mutation.write().equals(write))throw new IOException("provider write not lent by current durable journal");
        verifyBytes(0,header,0,header.length);verifyBytes(row.frame.offset,row.frame.bytes,0,28);
        verifyBytes(row.frame.offset+row.offset,row.frame.bytes,row.offset,row.length);
    }
    void retire()throws IOException{
        verifyAll();close();
        if(!Objects.equals(identity,fileIdentity(file)))throw new IOException("provider rescue journal replaced before retirement");
        Files.delete(file);RescueFilesystem.syncDirectory(file.getParent());
    }
    @Override public void close()throws IOException{if(!closed){closed=true;channel.close();}}
}
