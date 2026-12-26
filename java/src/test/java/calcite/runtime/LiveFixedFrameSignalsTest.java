package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;

/** The physical frame sidecar is read-only; the actual comparator consumes its per-level projection. */
public final class LiveFixedFrameSignalsTest {
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final BlockPos C=new BlockPos(3,64,3), BLOCK=C.offset(1,0,0), FRAME=C.offset(2,0,0);
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static CompoundTag frame(int id,BlockPos p,Direction d,int rotation,boolean glow,boolean fixed,boolean empty){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+(glow?"glow_item_frame":"item_frame")));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(2026,id)));
        f.put("block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(p.x()+.5),new DoubleTag(p.y()+.5),new DoubleTag(p.z()+.5))));
        f.put("Facing",new ByteTag((byte)d.ordinal()));f.put("Fixed",new ByteTag((byte)(fixed?1:0)));
        f.put("ItemRotation",new ByteTag((byte)rotation));
        if(!empty)f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stick"),"count",new IntTag(1))));
        return new CompoundTag(f);
    }
    private static CompoundTag loadRow(int id,boolean glow,int variant,boolean empty){
        var m=new LinkedHashMap<>(frame(id,FRAME,Direction.EAST,5,glow,true,empty).children());
        var body=FRAME.offset(2,3,1);
        m.put("Pos",new ListTag(6,List.of(new DoubleTag(body.x()+.25),new DoubleTag(body.y()+.5),new DoubleTag(body.z()+.75))));
        switch(variant){
            case 0 -> {} // canonical anchor wins, not matching the saved body
            case 1 -> m.put("block_pos",new IntArrayTag(new int[]{FRAME.x(),FRAME.y(),FRAME.z(),777}));
            case 2 -> m.put("block_pos",new IntArrayTag(new int[]{FRAME.x(),body.y()+16,FRAME.z()}));
            case 3 -> m.put("Facing",new IntTag(263)); // low byte 7 -> UP
            case 4 -> m.put("Facing",new DoubleTag(-5.75)); // Number.intValue -> -5 -> EAST
            case 5 -> m.remove("Facing");
            case 6 -> m.put("Facing",new StringTag("unknown"));
            case 7 -> {m.put("Fixed",new ShortTag((short)257));m.put("ItemRotation",new IntTag(25));}
            case 8 -> {m.put("Fixed",new DoubleTag(1.75));m.put("ItemRotation",new DoubleTag(10.9));}
            case 9 -> m.put("ItemRotation",new StringTag("unknown"));
            case 10 -> m.put("ItemRotation",new DoubleTag(500.25)); // byte saturates to 127 -> rotation 7
            case 11 -> m.put("ItemRotation",new ByteTag((byte)-8)); // signed %8 is zero
            default -> throw new AssertionError();
        }
        return new CompoundTag(m);
    }
    static final class Space implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return p.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError();}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 0;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    static int state(String id,Map<String,String> props){
        var f=new LinkedHashMap<String,Tag>();props.forEach((s,v)->f.put(s,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(f))));
    }
    static class Storage implements TicketedStockChunks.Storage{
        public Optional<FreshStockLighting.Full> load(ChunkPos p){
            var col=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(p,0);
            if(p.equals(CENTER)){
                var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(var at:List.of(C,BLOCK)){
                    int s=at.equals(C)?state("comparator",Map.of("facing","east","mode","compare","powered","false")):state("stone",Map.of());
                    col.setBlock(at.x(),at.y(),at.z(),s);pal.set(at.x(),at.y()&15,at.z(),s);
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(pal.kind(),R.blockStates(),pal));
                var f=new LinkedHashMap<>(doc.tag().children());
                f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),
                        "x",new IntTag(C.x()),"y",new IntTag(C.y()),"z",new IntTag(C.z()),"OutputSignal",new IntTag(0))))));
                doc=doc.withTag(new CompoundTag(f));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(p,col,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError();}
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){if(!permit.get())throw new AssertionError();}
    }
    static class Immediate extends AbstractExecutorService{
        public void execute(Runnable task){task.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long n,TimeUnit u){return false;}
    }
    static int signal(LiveBlockUpdates blocks,LivePlayWorld world){
        blocks.tick(blocks.blockKind(world.state(C).orElseThrow()),C);
        return ((IntTag)world.blockEntity(C).orElseThrow().children().get("OutputSignal")).value();
    }
    static void exercise(Path dir)throws Exception{
        var rows=new ArrayList<CompoundTag>();
        rows.add(loadRow(1,false,4,false));
        rows.add(frame(2,FRAME,Direction.NORTH,4,true,true,false));
        var empty=FRAME.offset(0,0,1);rows.add(frame(3,empty,Direction.EAST,6,true,true,true));
        var dup=FRAME.offset(0,0,2);rows.add(frame(4,dup,Direction.EAST,0,true,true,false));rows.add(frame(5,dup,Direction.EAST,7,false,true,false));
        var other=FRAME.offset(0,0,3);rows.add(frame(6,other,Direction.UP,0,false,false,false));
        var mixed=FRAME.offset(0,0,4);rows.add(frame(7,mixed,Direction.SOUTH,1,false,true,false));rows.add(frame(8,mixed,Direction.SOUTH,2,false,false,false));
        var invalid=FRAME.offset(0,0,5);var fields=new LinkedHashMap<>(frame(9,invalid,Direction.WEST,2,true,true,false).children());
        fields.put("Item",new CompoundTag(Map.of("id",new StringTag("unknown:unloaded"))));rows.add(new CompoundTag(fields));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(CENTER,rows,1,()->{});
        var before=store.read(CENTER);
        var owner=new LiveItemEntities(new Space(),store,()->{throw new AssertionError();},()->{throw new AssertionError();});
        try(var level=new TicketedStockLevel(2,1,new Storage(),p->{throw new AssertionError("no generation");},new Immediate(),false,TICKS,()->0L,new SavedChunkFeed.Dimension(0,16,false));
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
            new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
            })){
            var pearl=new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31));
            var retained=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)retained.add(new TicketSavedData.Restored(new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            retained.add(pearl);level.restoreTickets(retained);
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);}
            level.promoteWaitingBodies();level.settleBetweenTicks();eq(level.entitiesListed(CENTER),true);
            var world=new LivePlayWorld(level,false,e->{});world.bind(sim);
            var fluid=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String id){}public void blockChanged(BlockPos p){}
            },new Random(0),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,id->R.blockType(R.blockStates().decode(new StringTag(id))),fluid,64);
            blocks.bindFrameSignals(level,owner);
            eq(signal(blocks,world),0);owner.activate(CENTER);eq(signal(blocks,world),6);
            eq(owner.frameSignal(FRAME.offset(2,3,1),Direction.EAST),OptionalInt.empty());
            eq(owner.frameSignal(FRAME,Direction.NORTH),OptionalInt.of(5));eq(owner.frameSignal(FRAME,Direction.SOUTH),OptionalInt.empty());
            eq(owner.frameSignal(empty,Direction.EAST),OptionalInt.of(0));eq(owner.frameSignal(dup,Direction.EAST),OptionalInt.empty());
            eq(owner.frameSignal(other,Direction.UP),OptionalInt.empty());eq(owner.frameSignal(mixed,Direction.SOUTH),OptionalInt.empty());
            eq(owner.frameSignal(invalid,Direction.WEST),OptionalInt.empty());
            owner.flush(2,()->{throw new AssertionError("read-only frame activated a save");});
            for(int i=0;i<=ChunkTickets.Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            eq(level.entitiesListed(CENTER),false);eq(level.fullResident(CENTER),true);eq(signal(blocks,world),0);
            level.restoreTickets(List.of(pearl));level.promoteWaitingBodies();level.settleBetweenTicks();eq(signal(blocks,world),6);
            owner.unload(CENTER);eq(signal(blocks,world),0);owner.activate(CENTER);eq(signal(blocks,world),6);
        }
        var after=new ItemEntityAnvil(dir).read(CENTER);eq(before.digest(),after.digest());eq(before.entities(),after.entities());
    }
    static String nativeRows(){
        var table=new StringBuilder();
        for(int k=0;k<2;k++)for(var dir:Direction.values())for(int rot=0;rot<8;rot++){
            var other=Direction.values()[(dir.ordinal()+1)%6];
            var no=frame(1,FRAME,dir,rot,k!=0,true,true);
            var yes=frame(1,FRAME,dir,rot,k!=0,true,false);
            var beside=frame(2,FRAME,other,0,k!=0,true,true);
            var duplicate=frame(3,FRAME,dir,0,k!=0,true,true);
            table.append(k).append(' ').append(dir.ordinal()).append(' ').append(rot);
            for(var rows:List.of(List.of(no),List.of(yes),List.of(yes,beside),List.of(yes,beside,duplicate))){
                int value=FixedFrameSignals.read(CENTER,rows).get(FRAME,dir).orElse(-1);
                table.append(' ').append(value);
            }
            table.append('\n');
        }
        return table.toString();
    }
    static String nativeLoadRows(){
        var table=new StringBuilder();
        var body=FRAME.offset(2,3,1);
        for(int k=0;k<2;k++)for(int mode=0;mode<12;mode++)for(int empty=0;empty<2;empty++){
            var row=loadRow(1,k!=0,mode,empty!=0);
            var alone=FixedFrameSignals.read(CENTER,List.of(row));
            var dup=FixedFrameSignals.read(CENTER,List.of(row,loadRow(2,k!=0,mode,true)));
            table.append(k).append(' ').append(mode).append(' ').append(empty);
            for(var p:List.of(FRAME,body))for(var d:Direction.values()){
                table.append(' ').append(alone.get(p,d).orElse(-1)).append(' ').append(dup.get(p,d).orElse(-1));
            }
            table.append('\n');
        }
        return table.toString();
    }
    static void refuseOdd(){
        var row=loadRow(1,false,0,false);
        var m=new LinkedHashMap<>(row.children());m.put("block_pos",new IntArrayTag(new int[]{16,67,3}));
        eq(FixedFrameSignals.read(CENTER,List.of(new CompoundTag(m))),null);
        m=new LinkedHashMap<>(row.children());m.put("Fixed",new FloatTag(.5f));
        eq(FixedFrameSignals.read(CENTER,List.of(new CompoundTag(m))).get(FRAME,Direction.EAST),OptionalInt.empty());
        m=new LinkedHashMap<>(row.children());m.put("ItemRotation",new DoubleTag(-3.5));
        eq(FixedFrameSignals.read(CENTER,List.of(new CompoundTag(m))).get(FRAME,Direction.EAST),OptionalInt.empty());
    }
    public static void main(String[] args)throws Exception{
        String nativeTable=nativeRows();
        if(args.length==1&&args[0].equals("--load-table")){System.out.print(nativeLoadRows());return;}
        refuseOdd();
        eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(nativeLoadRows().getBytes(java.nio.charset.StandardCharsets.UTF_8))),
                "6b73896fe8de4194e503b7e1747354d69d177532684020f11b4715cbcf0951c1");
        if(args.length==1&&args[0].equals("--native-table")){System.out.print(nativeTable);return;}
        eq(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(nativeTable.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"d3198a79d7cbe73f99d22aa7bcbaf812dc627647a6b154d993ed81c32138e45c");
        var temp=Files.createTempDirectory("fixed-frame-owner-");
        try{exercise(temp);}finally{try(var walk=Files.walk(temp)){for(var q:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(q);}}
        System.out.println("stock fixed frame signals: physical Anvil, native saved anchor and number codecs, comparator 0/6/0/6/0/6, same-face conflicts, unsupported records, no saved changes");
    }
}
