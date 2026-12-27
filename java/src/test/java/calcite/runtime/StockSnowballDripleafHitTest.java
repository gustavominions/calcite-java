package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Real ownerless snowball ray into the actual stock leaf and durable full-tilt receipt. */
public final class StockSnowballDripleafHitTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,3,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] TILT={"none","unstable","partial","full"},FACE={"north","south","west","east"};
    private static final int DIRT=state("dirt"),KIND=state("big_dripleaf"),SENSOR_STATE=state("sculk_sensor","sculk_sensor_phase","inactive","power","0","waterlogged","false");
    private static final BlockPos SENSOR=new BlockPos(11,6,8);
    private static final UUID PLAYER=new UUID(4,1);
    private static final Stack SNOW=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private record Leaf(BlockPos at,int face,boolean wet,int tilt,boolean prior){
        int state(){return leaf(face,wet,tilt);}int full(){return leaf(face,wet,3);}int flat(){return leaf(face,wet,0);}
        int due(){return prior?10:101;}
    }
    private static List<Leaf> all(){
        var out=new ArrayList<Leaf>();
        for(int i=0;i<32;i++)out.add(new Leaf(new BlockPos(4+(i%2)*7,4+(i/4)*5,4+(i%4/2)*7),(i/2)%4,
                (i&1)!=0,i/8,i/8==1));
        return out;
    }
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int leaf(int f,boolean wet,int t){return state("big_dripleaf","facing",FACE[f],"waterlogged",""+wet,"tilt",TILT[t]);}
    private static int sensor(String phase,int power){return state("sculk_sensor","sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static CompoundTag event(BlockPos at){return new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),
            "pos",new ListTag(6,List.of(new DoubleTag(at.x()+.5),new DoubleTag(at.y()+.5),new DoubleTag(at.z()+.5))),
            "distance",new FloatTag(3)));}
    private static CompoundTag listener(BlockPos at,long time){
        var fields=new LinkedHashMap<String,Tag>();fields.put("tick",new LongTag(time));if(at!=null)fields.put("event",event(at));
        return new CompoundTag(Map.of("selector",new CompoundTag(fields),"event_delay",new IntTag(0)));
    }
    private static CompoundTag carried(BlockPos at,int delay){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),
            "event",event(at),"event_delay",new IntTag(delay)));}
    private static CompoundTag sensorRow(CompoundTag l,int frequency){return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
        "x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"listener",l,"last_vibration_frequency",new IntTag(frequency)));}
    private static final CompoundTag EMPTY=listener(null,-1);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private record Shot(int id,Leaf leaf,Vec3 start,boolean owned,boolean malformed,boolean veto){
        UUID uuid(){return new UUID(9,id);}
        Vec3 motion(){return new Vec3(0,-2,0);}
        CompoundTag saved()throws IOException{
            var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid()));
            if(owned)f.put("Owner",LiveItemEntities.uuidTag(PLAYER));if(malformed)f.put("Owner",new StringTag("malformed"));
            f.put("NoGravity",new ByteTag((byte)1));f.put("Item",StockItemData.toSavedPlay(SNOW));f.put("Pos",vec(start));f.put("Motion",vec(motion()));return new CompoundTag(f);
        }
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private record Edit(BlockPos p,int state,int flags){}
    private record Sound(BlockPos p,boolean down,float pitch,long seed){}
    private static float draw(int i){return (i%4)*.25F;}
    private static void packets(List<LiveBlockPublications.Packet> bodies,List<Sound> sounds,AtomicInteger index)throws IOException{
        for(var packet:bodies){
            var s=sounds.get(index.getAndIncrement());var p=s.p;
            var expected=new PlaySoundPackets.At(new PlaySoundPackets.Registered(s.down?391:392),PlaySoundPackets.Source.BLOCKS,
                    new PlaySoundPackets.Position(p.x()*8+4,p.y()*8+4,p.z()*8+4),1F,s.pitch,s.seed);
            eq(PlaySoundPackets.decode(packet.body()),expected);eq(packet.effect(),new Vec3(p.x()+.5,p.y()+.5,p.z()+.5));
            var bytes=ByteBuffer.allocate(32).put((byte)120).put((byte)(s.down?0x88:0x89)).put((byte)3).put((byte)4)
                    .putInt(p.x()*8+4).putInt(p.y()*8+4).putInt(p.z()*8+4).putFloat(1F).putFloat(s.pitch).putLong(s.seed).array();
            check(Arrays.equals(packet.body(),bytes),"exact native-format tilt sound");
        }
    }
    private static void run(String mode)throws Exception{
        boolean many=mode.equals("all"),sensor=mode.equals("sensor")||mode.equals("refusal")||mode.equals("busy"),
            refusal=mode.equals("refusal"),accept=many||mode.equals("sensor")||refusal;
        var leaves=many?all():List.of(new Leaf(new BlockPos(8,6,8),2,false,0,false));
        var shots=new ArrayList<Shot>();
        var shapes=MovementShapeCatalog.builtin();int empty=0;
        for(var l:leaves){
            var boxes=shapes.byState(l.state()).boxes();
            if(boxes.isEmpty()){eq(l.tilt,3);empty++;continue;}
            var b=boxes.stream().max(Comparator.comparingDouble(Aabb::maxY)).orElseThrow();
            var at=l.at;shots.add(new Shot(shots.size()+1,l,new Vec3(at.x()+(b.minX()+b.maxX())*.5,at.y()+1.75,at.z()+(b.minZ()+b.maxZ())*.5),
                    mode.equals("owner"),mode.equals("malformed"),mode.equals("veto")));
        }
        if(many){eq(empty,8);eq(shots.size(),24);}
        var initial=new ArrayList<CompoundTag>();for(var s:shots)initial.add(s.saved());
        var dir=Files.createTempDirectory("snowball-stock-dripleaf");var disk=new Columns(dir.resolve("region"),leaves,sensor,mode.equals("busy"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));store.initializeIfAbsent(COL,initial,0,()->{});
        var age=new AtomicLong();var edits=new ArrayList<Edit>();var sounds=new ArrayList<Sound>();var trace=new ArrayList<String>();
        var draws=new AtomicInteger();var soundReads=new AtomicInteger();var seeds=new AtomicLong(700);
        var random=new RandomGenerator(){public long nextLong(){throw new AssertionError("extra random");}public float nextFloat(){return draw(draws.getAndIncrement());}};
        try{
            for(int pass=0;pass<(accept?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var particles=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var pubs=new LiveBlockPublications();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());
                        var edit=new Edit(p,e.block().stateId(),wref[0].updateFlags());edits.add(edit);trace.add("flags:"+p);
                        bref[0].changed(e,edit.flags);
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,shapes, new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            if(p.equals(SENSOR)&&sensor){trace.add("sensorSound");return;}
                            var down=id.endsWith("tilt_down");eq(id,"minecraft:block.big_dripleaf.tilt_"+(down?"down":"up"));eq(volume,1F);
                            eq(Float.floatToRawIntBits(pitch),Float.floatToRawIntBits(LiveBigDripleafTilt.pitch(draw(draws.get()-1))));
                            long seed=seeds.getAndIncrement();sounds.add(new Sound(p,down,pitch,seed));trace.add("sound:"+p);
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seed);
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((from,to,ticks)->{eq(to,SENSOR);particles.add(ticks);return true;});
                    blocks.projectileDripleafVibrations(vibrations::projectileDripleafCandidate);blocks.dripleafVibrations(vibrations::dripleafChanged);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var physics=new LiveItemPhysics(level,shapes,0,48,world,false,true);physics.blockImpacts(blocks);
                    var items=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(!(mode.equals("unlisted")&&x==1&&z==1))items.activate(new ChunkPos(x,z));
                    items.arrowFlightPlayers(mode.equals("online")?Set.of(PLAYER):Set.of());
                    if(pass==1){
                        eq(items.snowballViews(),List.of());
                        for(var l:leaves)eq(world.state(l.at).orElseThrow(),l.full());
                        if(sensor){
                            var p=leaves.getFirst().at;eq(world.blockEntity(SENSOR),Optional.of(sensorRow(listener(p,1),3)));
                            age.set(2);sim.tickAt(true,2,0);eq(world.blockEntity(SENSOR),Optional.of(sensorRow(carried(p,2),3)));
                            age.set(3);sim.tickAt(true,3,0);
                            age.set(4);sim.tickAt(true,4,0);eq(world.state(SENSOR).orElseThrow(),sensor("active",10));
                            eq(world.blockEntity(SENSOR),Optional.of(sensorRow(EMPTY,11)));eq(particles,List.of(3,3));
                            age.set(34);sim.tickAt(true,34,0);age.set(44);sim.tickAt(true,44,0);eq(world.state(SENSOR).orElseThrow(),SENSOR_STATE);eq(draws.get(),3);
                        }else{
                            age.set(9);sim.tickAt(true,9,0);for(var l:leaves)eq(world.state(l.at).orElseThrow(),l.full());
                            age.set(10);sim.tickAt(true,10,0);for(var l:leaves)eq(world.state(l.at).orElseThrow(),l.prior?l.flat():l.full());
                        }
                        age.set(100);sim.tickAt(true,100,0);
                        for(var l:leaves)eq(world.state(l.at).orElseThrow(),l.prior?l.flat():l.full());
                        age.set(101);sim.tickAt(true,101,0);
                        for(var l:leaves){eq(world.state(l.at).orElseThrow(),l.tilt==3?l.full():l.flat());check(!world.hasBlockTick(KIND,l.at),"release queue consumed");}
                        if(sensor)eq(world.blockEntity(SENSOR),Optional.of(sensorRow(listener(leaves.getFirst().at,101),11)));
                        packets(pubs.drain(),sounds,soundReads);eq(draws.get(),shots.size()*2+(sensor?2:0));eq(soundReads.get(),sounds.size());
                        continue;
                    }
                    var gate=new ArrayList<Shot>();var byId=new HashMap<UUID,Shot>();shots.forEach(s->byId.put(s.uuid(),s));
                    for(var s:shots){var p=s.start;var hit=physics.traceProjectile(p,new Vec3(p.x(),p.y()-2*.99F,p.z()));
                        check(hit!=null&&!hit.missed()&&!hit.border(),"actual leaf ray "+s);eq(hit.block(),s.leaf.at);}
                    items.projectileImpact(e->{var s=byId.get(e.projectileUuid());check(s!=null,"known shot");eq(e.block(),s.leaf.at);gate.add(s);return !s.veto;});
                    age.set(1);sim.tickAt(true,1,0);
                    if(refusal){
                        disk.refuse=true;
                        try{items.tick(List.of(COL),1,2);throw new AssertionError("expected physical leaf refusal");}
                        catch(IOException e){check(e.getMessage().contains("dripleaf refusal"),"real terrain refusal");}
                        eq(sounds,List.of());eq(edits,List.of());eq(draws.get(),0);eq(items.snowballBursts(),List.of());
                        eq(store.read(COL).entities(),initial);eq(items.snowballViews().size(),1);
                        var saved=disk.read(COL).orElseThrow();eq(SavedChunkFeed.decodeStock(saved,BOUNDS).world().block(8,6,8),leaves.getFirst().state());
                        eq(saved.tag().children().get("block_entities"),new ListTag(10,List.of(sensorRow(EMPTY,3))));
                        try{items.unload(COL);throw new AssertionError("pending source should remain");}catch(IllegalStateException expected){}
                        disk.refuse=false;items.flush(1,()->{});
                    }else items.tick(List.of(COL),1,2);
                    eq(gate.size(),shots.size());
                    if(accept){
                        eq(edits,gate.stream().map(s->new Edit(s.leaf.at,s.leaf.full(),2)).toList());
                        eq(sounds.size(),shots.size());eq(draws.get(),shots.size());
                        var order=new ArrayList<String>();for(var s:gate){order.add("flags:"+s.leaf.at);order.add("sound:"+s.leaf.at);}eq(trace,order);
                        for(var l:leaves){eq(world.state(l.at).orElseThrow(),l.full());eq(world.hasBlockTick(KIND,l.at),l.tilt!=3);}
                        if(sensor){var p=leaves.getFirst().at;eq(world.blockEntity(SENSOR),Optional.of(sensorRow(listener(p,1),3)));}
                        eq(items.snowballBursts().size(),shots.size());eq(items.snowballViews(),List.of());
                        items.flush(1,()->{});eq(store.read(COL).entities(),List.of());eq(draws.get(),shots.size());
                        packets(pubs.drain(),sounds,soundReads);eq(soundReads.get(),sounds.size());
                    }else{
                        eq(edits,List.of());eq(sounds,List.of());eq(draws.get(),0);eq(pubs.drain(),List.of());
                        for(var l:leaves)eq(world.state(l.at).orElseThrow(),l.state());
                        items.flush(1,()->{});eq(store.read(COL).entities().size(),mode.equals("veto")?1:0);
                    }
                }
                if(accept){
                    var saved=TICKS.read(COL,disk.read(COL).orElseThrow().tag());
                    eq(saved.blocks().size(),pass==0?shots.size():0);
                    if(pass==0)for(var s:shots)check(saved.blocks().contains(new ScheduledBlockTicks.Saved(KIND,s.leaf.at,s.leaf.due()-1,0)),"absolute preserved due "+s.leaf);
                }
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        check(!LiveSavedVibrations.takesCandidate(1,1,3,11,3,2),"equal-position projectile_land loses frequency tie");
        for(var mode:List.of("all","sensor","refusal","busy","owner","malformed","veto","online","unlisted"))run(mode);
        System.out.println("ownerless snowball dripleaf: 24 physical facing/wet/tilt rays, 8 full noncolliders, 26 committed hits + cold releases, 52 exact sound bodies/draws, pending 10-vs100 timers, guarded source-less frequency11 selectors and physical retry, six refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final List<Leaf> leaves;final boolean sensor,busy;boolean refuse;
        Columns(Path dir,List<Leaf> leaves,boolean sensor,boolean busy)throws IOException{this.dir=Files.createDirectories(dir);this.leaves=leaves;this.sensor=sensor;this.busy=busy;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                var states=new LinkedHashMap<BlockPos,Integer>();for(var l:leaves){states.put(l.at,l.state());states.put(l.at.offset(0,-1,0),DIRT);}
                if(sensor)states.put(SENSOR,SENSOR_STATE);
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<3;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL))for(var e:states.entrySet()){var at=e.getKey();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){
                    var prior=leaves.stream().filter(Leaf::prior).map(l->new ScheduledBlockTicks.Saved(KIND,l.at,10,0)).toList();
                    if(!prior.isEmpty())f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(prior,List.of())).children());
                    if(sensor)f.put("block_entities",new ListTag(10,List.of(sensorRow(busy?carried(leaves.getFirst().at,3):EMPTY,3))));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"real physical compare");
            if(refuse&&p.equals(COL)&&SavedChunkFeed.decodeStock(after,BOUNDS).world().block(8,6,8)==leaves.getFirst().full())
                throw new IOException("dripleaf refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
