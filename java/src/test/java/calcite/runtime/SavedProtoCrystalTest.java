package calcite.runtime;

import calcite.world.*;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** CAL-2837's three End columns, exercising storage promotion, not crystal ticking or input replay. */
public final class SavedProtoCrystalTest {
    private static final List<ChunkPos> POS=List.of(new ChunkPos(2,-2),new ChunkPos(2,0),new ChunkPos(2,1));
    private static final SavedChunkTicks.Names NONE=new SavedChunkTicks.Names(){
        public int id(String name){throw new AssertionError(name);}
        public String name(int id){throw new AssertionError(id);}
    };
    private static final SavedChunkTicks TICKS=new SavedChunkTicks(NONE,NONE);
    private static final String END="minecraft:the_end";
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("regenerated "+p);};
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-saved-uuids");
        try{run(root);}finally{try(var files=Files.walk(root)){
            for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
        }}
        System.out.println("SavedProtoCrystalTest: three End crystals, same/reopened owner, stale/collision guards and paired journal recovery");
    }
    private static void run(Path base)throws Exception{
        var world=Files.createDirectories(base.resolve("world"));var journal=base.resolve("journal");
        SavedWorldStartTest.setUp(world);
        var end=world.resolve("dimensions/minecraft/the_end");var region=end.resolve("region");var entities=end.resolve("entities");
        var settingsPath=world.resolve("data/minecraft/world_gen_settings.dat");
        CompoundTag settings;
        try(var in=new GZIPInputStream(Files.newInputStream(settingsPath))){
            settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
        var oldTerrain=new HashMap<ChunkPos,ChunkNbtDocument>();
        var oldSide=new HashMap<ChunkPos,CompoundTag>();
        var named=new HashMap<ChunkPos,CompoundTag>();
        var neighbors=new LinkedHashSet<ChunkPos>();
        for(var p:POS)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)neighbors.add(new ChunkPos(p.x()+x,p.z()+z));
        for(var p:neighbors){
            var doc=ChunkNbtDocument.createFull(p,0);
            put(region,p,field(doc,"isLightOn",new ByteTag((byte)1)).bytes());
        }
        for(int i=0;i<POS.size();i++){
            var p=POS.get(i);var crystal=row(p,i+1);named.put(p,crystal);
            var doc=field(ChunkNbtDocument.createFull(p,0),"status",new StringTag(i==1?"minecraft:light":"minecraft:initialize_light"));
            if(i==1)doc=field(doc,"isLightOn",new ByteTag((byte)1));
            doc=field(field(doc,"entities",new ListTag(10,List.of(crystal))),"fixture:mark",new IntTag(i));
            put(region,p,doc.bytes());oldTerrain.put(p,doc);
            var old=i==2?List.<CompoundTag>of():List.of(change(row(p,100+i),"id",new StringTag("minecraft:endermite")));
            var prior=new LinkedHashMap<>(EntityChunkData.writeCurrent(p,old).children());
            if(i!=2)prior.put("fixture:sidecar",new StringTag("keep exactly"));var side=new CompoundTag(prior);
            if(i!=2)put(entities,p,nbt(side));oldSide.put(p,side);
        }
        // No write-ahead journal means no two-file transfer, even of legitimate named rows.
        try(var owner=SavedWorldStart.open(world)){
            var disk=owner.openStockChunkStorage(END,settings,TICKS,FreshStockLighting::project);
            assert disk.borderProbe().orElseThrow().inspect(POS.getFirst())==TicketedStockChunks.BorderSlot.OCCUPIED;
        }
        for(int session=0;session<2;session++)try(var owner=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(END,settings,TICKS,FreshStockLighting::project);
            if(session==0){
                checkRefusals(disk,region,entities,oldTerrain.get(POS.getFirst()),oldSide.get(POS.getFirst()));
                // Hold all three across a cold stop; one is promoted by this original owner.
                for(var p:POS)hold(disk,p);
                promote(disk,POS.getFirst());
            }else for(int i=1;i<POS.size();i++)promote(disk,POS.get(i));
        }
        for(var p:POS)checkFull(region,entities,p,oldSide.get(p),named.get(p));
        // The first owner's journal was retired on reopen. Each of the two new promotions
        // appends one frame containing both images. Startup below validates its CRC and records.
        int paired=0;
        try(var files=Files.list(journal)){
            for(var f:files.toList()){
                var frames=ByteBuffer.wrap(Files.readAllBytes(f)).order(ByteOrder.LITTLE_ENDIAN);
                frames.position("calcite-rescue\n".length());
                while(frames.hasRemaining()){
                    int len=frames.getInt();frames.getInt();int start=frames.position();
                    frames.getLong();frames.getLong();int entries=frames.getInt();
                    if(entries==2)paired++;
                    frames.position(start+len);
                }
            }
        }
        assert paired==2:paired;
        var a=POS.get(1);var b=POS.get(2);
        put(region,a,oldTerrain.get(a).bytes()); // only entities reached disk
        try(var file=AnvilRegionFile.open(entities,b.regionX(),b.regionZ(),true)){file.clear(b,1);} // only terrain reached disk
        try(var owner=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
            for(var p:POS)checkFull(region,entities,p,oldSide.get(p),named.get(p));
        }
    }
    private static void hold(TicketedStockChunks.Storage disk,ChunkPos pos)throws Exception{
        var probe=disk.borderProbe().orElseThrow().inspect(pos);
        assert probe instanceof TicketedStockChunks.SavedDecoration;
        var graph=new ChunkDistanceManager();
        try(var workers=Executors.newSingleThreadExecutor();var chunks=new TicketedStockChunks(graph,disk,NO_GENERATION,
                workers,false,TICKS,()->0L,BOUNDS,p->{},e->{})){
            graph.addTicket(pos.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
            assert chunks.advance(pos,true);workers.submit(()->{}).get();assert !chunks.advance(pos,false);
            assert chunks.full(pos).isEmpty()&&chunks.ready(pos).isEmpty();
        }
        assert ((TicketedStockChunks.SavedDecoration)disk.borderProbe().orElseThrow().inspect(pos))
                .document().tag().children().containsKey("entities");
    }
    private static void promote(TicketedStockChunks.Storage disk,ChunkPos p)throws Exception{
        var graph=new ChunkDistanceManager();
        try(var workers=Executors.newSingleThreadExecutor();var chunks=new TicketedStockChunks(graph,disk,NO_GENERATION,
                workers,false,TICKS,()->0L,BOUNDS,k->{},e->{})){
            graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
            assert chunks.advance(p,true);workers.submit(()->{}).get();chunks.advance(p,false);
            assert chunks.ready(p).isPresent();
        }
    }
    private static void checkRefusals(TicketedStockChunks.Storage disk,Path region,Path entities,
            ChunkNbtDocument doc,CompoundTag side)throws Exception{
        var p=doc.position();var own=row(p,1);var permit=new AtomicBoolean(true);
        for(var invalid:List.of(new ListTag(10,List.of(own,own)),
                new ListTag(10,List.of(change(own,"UUID",placeholder(p)))),
                new ListTag(10,List.of(change(own,"calcite:seeded_uuid",new ByteTag((byte)1)))),
                new ListTag(10,List.of(change(own,"UUID",new IntArrayTag(new int[]{7})))),
                new ListTag(10,List.of(row(new ChunkPos(p.x()+1,p.z()),2))),
                new ListTag(10,List.of(change(own,"id",new StringTag("minecraft:pig")))))){
            var refused=field(doc,"entities",invalid);put(region,p,refused.bytes());
            assert disk.borderProbe().orElseThrow().inspect(p)==TicketedStockChunks.BorderSlot.OCCUPIED;
            try{disk.readForTicket(p,permit,NO_GENERATION,null);throw new AssertionError("unsupported proto accepted");}
            catch(IOException expected){assert expected.getMessage().contains("unsupported"):expected;}
            assert Arrays.equals(read(region,p),refused.bytes())&&Arrays.equals(read(entities,p),nbt(side));
        }
        put(region,p,doc.bytes());
        var held=((TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(p,permit,NO_GENERATION,null)).body().orElseThrow().document();
        var replacement=change(side,"fixture:newer",new LongTag(700));
        put(entities,p,nbt(replacement));
        try{disk.save(p,held,field(held,"isLightOn",new ByteTag((byte)1)),permit);throw new AssertionError("stale sidecar");}
        catch(IOException expected){assert expected.getMessage().contains("sidecar changed"):expected;}
        assert Arrays.equals(read(region,p),doc.bytes())&&Arrays.equals(read(entities,p),nbt(replacement));
        var clash=change(side,"Entities",new ListTag(10,List.of(own)));put(entities,p,nbt(clash));
        try{disk.readForTicket(p,permit,NO_GENERATION,null);throw new AssertionError("duplicate UUID");}
        catch(IOException expected){assert expected.getMessage().contains("collision"):expected;}
        assert Arrays.equals(read(region,p),doc.bytes())&&Arrays.equals(read(entities,p),nbt(clash));
        put(entities,p,nbt(side));
    }
    private static void checkFull(Path region,Path entities,ChunkPos pos,CompoundTag prior,CompoundTag added)throws Exception{
        var doc=ChunkNbtDocument.read(read(region,pos));
        assert doc.status().orElseThrow().equals("minecraft:full")&&!doc.tag().children().containsKey("entities");
        var rows=new ArrayList<Tag>(((ListTag)prior.children().get("Entities")).elements());rows.add(added);
        var root=(CompoundTag)NbtCodec.readNamed(read(entities,pos),NbtCodec.DEFAULT_LIMITS).tag();
        assert root.equals(change(prior,"Entities",new ListTag(10,rows))):root;
    }
    private static IntArrayTag placeholder(ChunkPos p){
        var rng=new WorldgenRandom.Xoroshiro(p.pack());
        long high=(rng.nextLong()&~0xf000L)|0x4000L,low=(rng.nextLong()&Long.MAX_VALUE>>>1)|Long.MIN_VALUE;
        return new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low});
    }
    private static CompoundTag row(ChunkPos pos,int seq){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:end_crystal"),"UUID",new IntArrayTag(new int[]{42,seq,55,-seq}),
                "Pos",new ListTag(6,List.of(new DoubleTag((pos.x()<<4)+1.5),new DoubleTag(80),new DoubleTag((pos.z()<<4)+8.5))),
                "ShowBottom",new ByteTag((byte)1),"fixture:custom",new LongTag(seq)));
    }
    private static ChunkNbtDocument field(ChunkNbtDocument doc,String key,Tag value){
        return doc.withTag(change(doc.tag(),key,value));
    }
    private static CompoundTag change(CompoundTag tag,String key,Tag value){
        var fields=new LinkedHashMap<>(tag.children());fields.put(key,value);return new CompoundTag(fields);
    }
    private static byte[] nbt(CompoundTag tag)throws IOException{return NbtCodec.writeNamed(new Named("",tag));}
    private static void put(Path path,ChunkPos p,byte[] bytes)throws IOException{
        try(var f=AnvilRegionFile.open(path,p.regionX(),p.regionZ(),true)){f.write(p,bytes,AnvilCompression.DEFLATE,1);}
    }
    private static byte[] read(Path path,ChunkPos p)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(path,p.regionX(),p.regionZ())){return f.read(p).orElseThrow();}
    }
}
