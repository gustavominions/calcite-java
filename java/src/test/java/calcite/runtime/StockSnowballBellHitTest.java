package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Canonical ownerless snowball contact through actual bell collision shape. */
public final class StockSnowballBellHitTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,3,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] ATTACH={"floor","ceiling","single_wall","double_wall"};
    private static final Direction[] FACES={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int STONE=state("stone");
    private static final Stack SNOW=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private static final UUID PLAYER=new UUID(4,1);
    private record Bell(BlockPos at,int attach,Direction facing,boolean powered){
        int state(){return bell(attach,facing,powered);}
        Direction connection(){return attach==0?Direction.DOWN:attach==1?Direction.UP:facing;}
        Direction ringFace(){return attach<=1?facing:facing.ordinal()<4?Direction.WEST:Direction.NORTH;}
        Direction wrongFace(){return attach==0?(facing.ordinal()<4?Direction.WEST:Direction.NORTH):Direction.DOWN;}
    }
    private static List<Bell> allBells(){
        var out=new ArrayList<Bell>();
        for(int i=0;i<32;i++)out.add(new Bell(new BlockPos(4+(i%2)*7,4+(i/4)*5,4+(i%4/2)*7),i/8,FACES[(i/2)%4],(i&1)!=0));
        return List.copyOf(out);
    }
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int bell(int a,Direction f,boolean p){return state("bell","attachment",ATTACH[a],"facing",f.name().toLowerCase(Locale.ROOT),"powered",""+p);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void matrix(){
        double limit=(double).8124F;int n=0;
        for(var bell:allBells())for(Direction f:Direction.values())
            for(double y:new double[]{-.1,0,.25,.5,.75,Math.nextDown(limit),limit,Math.nextUp(limit),1}){
                boolean axis=bell.facing.ordinal()/2==f.ordinal()/2;
                boolean want=f.ordinal()>=2&&y<=limit&&(bell.attach==0?axis:bell.attach==1||!axis);
                eq(StockBellShape.properHit(bell.state(),f.ordinal(),y),want);n++;
            }
        eq(n,1728);
    }
    private static CompoundTag row(BlockPos p,boolean opaque){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:bell"));f.put("x",new IntTag(p.x()));
        f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        if(opaque)f.put("CustomName",new StringTag("opaque"));return new CompoundTag(f);
    }
    private record Shot(int id,Bell bell,Direction face,boolean ring,boolean owned,boolean malformed,boolean veto){
        UUID uuid(){return new UUID(9,id);}
        Vec3 start(){
            var p=face.move(bell.at);return new Vec3(bell.at.x()+.5+2*(p.x()-bell.at.x()),bell.at.y()+.5+2*(p.y()-bell.at.y()),bell.at.z()+.5+2*(p.z()-bell.at.z()));
        }
        Vec3 motion(){
            var p=face.opposite().move(bell.at);return new Vec3(3*(p.x()-bell.at.x()),3*(p.y()-bell.at.y()),3*(p.z()-bell.at.z()));
        }
        CompoundTag saved()throws IOException{
            var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid()));
            if(owned)f.put("Owner",LiveItemEntities.uuidTag(PLAYER));if(malformed)f.put("Owner",new StringTag("not a UUID"));
            f.put("NoGravity",new ByteTag((byte)1));f.put("Item",StockItemData.toSavedPlay(SNOW));f.put("Pos",vec(start()));f.put("Motion",vec(motion()));
            return new CompoundTag(f);
        }
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void sound(LiveBlockPublications.Packet p,Bell b,long seed)throws IOException{
        var at=b.at;eq(p.dimension(),DIM);eq(p.radius(),32D);eq(p.effect(),new Vec3(at.x()+.5,at.y()+.5,at.z()+.5));eq(p.except(),-1);
        eq(PlaySoundPackets.decode(p.body()),new PlaySoundPackets.At(new PlaySoundPackets.Registered(119),PlaySoundPackets.Source.BLOCKS,
                new PlaySoundPackets.Position(at.x()*8+4,at.y()*8+4,at.z()*8+4),2F,1F,seed));
        // Pinned native packet120, registered holder120 (id119), BLOCKS4.
        var expected=ByteBuffer.allocate(31).put((byte)120).put((byte)120).put((byte)4)
                .putInt(at.x()*8+4).putInt(at.y()*8+4).putInt(at.z()*8+4).putFloat(2F).putFloat(1F).putLong(seed).array();
        check(Arrays.equals(p.body(),expected),"native-format bell sound bytes");
    }
    private static void event(LiveBlockPublications.Packet p,Bell b,Direction face)throws IOException{
        var at=b.at;eq(p.dimension(),DIM);eq(p.radius(),64D);eq(p.effect(),new Vec3(at.x(),at.y(),at.z()));eq(p.except(),-1);
        var pos=new calcite.world.BlockPos(at.x(),at.y(),at.z());int kind=R.blockType(b.state());
        eq(PlayBlockEventPacket.decode(p.body()),new PlayBlockEventPacket(pos,1,face.ordinal(),kind));
        var expected=ByteBuffer.allocate(16).put((byte)8).putLong(pos.pack()).put((byte)1).put((byte)face.ordinal());
        int n=kind;while((n&~127)!=0){expected.put((byte)((n&127)|128));n>>>=7;}expected.put((byte)n);
        check(Arrays.equals(p.body(),Arrays.copyOf(expected.array(),expected.position())),"native-format event bytes");
    }
    private static void run(String mode)throws Exception{
        boolean all=mode.equals("all");var bells=all?allBells():List.of(allBells().getFirst());
        var shots=new ArrayList<Shot>();
        if(all){
            for(var b:bells){
                shots.add(new Shot(shots.size()+1,b,b.ringFace(),true,false,false,false));
                shots.add(new Shot(shots.size()+1,b,b.wrongFace(),false,false,false,false));
            }
            var b=bells.getFirst();
            shots.add(new Shot(shots.size()+1,b,b.ringFace(),true,false,false,false));
            shots.add(new Shot(shots.size()+1,b,b.ringFace(),false,true,false,false));
            shots.add(new Shot(shots.size()+1,b,b.ringFace(),false,false,true,false));
            shots.add(new Shot(shots.size()+1,b,b.ringFace(),false,false,false,true));
        }else{
            var b=bells.getFirst();shots.add(new Shot(1,b,b.ringFace(),false,false,false,false));
        }
        var dir=Files.createTempDirectory("snowball-bell-hit");var disk=new Columns(dir.resolve("region"),bells,mode);
        var store=new ItemEntityAnvil(dir.resolve("entities"));var age=new AtomicLong();
        var initial=new ArrayList<CompoundTag>();for(var s:shots)initial.add(s.saved());store.initializeIfAbsent(COL,initial,0,()->{});
        try{
            for(int pass=0;pass<(all?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("bell does not schedule");}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols){bref[0].bells.tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.FORCED,31)));
                    level.restoreTickets(tickets);
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(mode.equals("changed")&&wref[0].updateFlags()==2)return;
                        throw new AssertionError("projectile ring never changes bell terrain state");
                    });wref[0]=world;world.bind(sim);
                    var pubs=new LiveBlockPublications();var got=new ArrayList<BlockPos>();var seq=new AtomicLong(700);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            eq(id,"minecraft:block.bell.use");eq(volume,2F);eq(pitch,1F);got.add(p);pubs.stockBlockSound(DIM,p,id,volume,pitch,seq.getAndIncrement());
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;blocks.bells.feedback(pubs,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,48,world,false,true);
                    physics.blockImpacts(blocks);
                    var items=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)if(!(mode.equals("unlisted")&&x==3&&z==3))items.activate(new ChunkPos(x,z));
                    items.arrowFlightPlayers(mode.equals("online")?Set.of(PLAYER):Set.of());
                    if(pass==1){
                        eq(items.snowballViews().size(),1);
                        for(var b:bells){eq(world.state(b.at).orElseThrow(),b.state());eq(world.blockEntity(b.at),Optional.of(row(b.at,false)));
                            eq(blocks.bells.shake(b.at),OptionalInt.empty());}
                        blocks.bells.runEvents(Set.of(new BlockPos.ChunkPos(0,0)));eq(pubs.drain(),List.of());continue;
                    }
                    var hitOrder=new ArrayList<Shot>();var map=new HashMap<UUID,Shot>();for(var s:shots)map.put(s.uuid(),s);
                    for(var s:shots){
                        var p=s.start();var v=s.motion();var to=new Vec3(p.x()+v.x()*.99F,p.y()+v.y()*.99F,p.z()+v.z()*.99F);
                        var hit=physics.traceProjectile(p,to);
                        check(hit!=null&&!hit.missed()&&!hit.border(),"actual hit "+s);eq(hit.block(),s.bell.at);eq(hit.face(),s.face);
                        if(all&& !s.owned&&!s.malformed&&!s.veto)
                            eq(StockBellShape.properHit(s.bell.state(),hit.face().ordinal(),hit.point().y()-s.bell.at.y()),s.ring);
                    }
                    items.projectileImpact(e->{var s=map.get(e.projectileUuid());check(s!=null,"known snowball");eq(e.block(),s.bell.at);eq(e.entity(),null);hitOrder.add(s);
                        if(mode.equals("changed"))try{
                            check(world.replace(s.bell.at,bell(0,Direction.EAST,false),2).isPresent(),"physical facing edit during existing impact callback");
                        }catch(IOException failure){throw new UncheckedIOException(failure);}
                        return !s.veto;});
                    age.set(1);sim.tickAt(true,1,0);items.tick(List.of(COL),1,2);
                    eq(hitOrder.size(),shots.size());
                    var accepted=hitOrder.stream().filter(Shot::ring).toList();
                    eq(got,accepted.stream().map(s->s.bell.at).toList());
                    var sounds=pubs.drain();eq(sounds.size(),accepted.size());
                    for(int i=0;i<sounds.size();i++)sound(sounds.get(i),accepted.get(i).bell,700+i);
                    eq(items.snowballViews().size(),all?1:0);eq(items.snowballBursts().size(),shots.size()-(all?1:0));
                    items.flush(1,()->{});eq(store.read(COL).entities().size(),all?1:0);
                    for(var b:bells)eq(world.state(b.at).orElseThrow(),mode.equals("changed")?bell(0,Direction.EAST,false):b.state());
                    if(all){
                        blocks.bells.runEvents(Set.of());eq(pubs.drain(),List.of());
                        for(var b:bells)eq(blocks.bells.shake(b.at),OptionalInt.of(0));
                        age.set(2);sim.tickAt(true,2,0);for(var b:bells)eq(blocks.bells.shake(b.at),OptionalInt.of(1));
                        blocks.bells.runEvents(Set.of(new BlockPos.ChunkPos(0,0)));
                        var expected=new LinkedHashMap<Bell,Direction>();for(var s:accepted)expected.putIfAbsent(s.bell,s.face);
                        var events=pubs.drain();eq(events.size(),32);int i=0;
                        for(var e:expected.entrySet()){event(events.get(i++),e.getKey(),e.getValue());eq(blocks.bells.shake(e.getKey().at),OptionalInt.of(0));}
                        for(int t=1;t<=50;t++){
                            age.set(t+2);sim.tickAt(true,t+2,0);
                            for(var b:bells)eq(blocks.bells.shake(b.at),t==50?OptionalInt.empty():OptionalInt.of(t));
                        }
                    }else{
                        blocks.bells.runEvents(Set.of(new BlockPos.ChunkPos(0,0)));
                        eq(blocks.bells.shake(bells.getFirst().at),OptionalInt.empty());eq(pubs.drain(),List.of());
                    }
                }
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        matrix();for(String mode:List.of("all","online","unlisted","listener","opaque","changed"))run(mode);
        System.out.println("ownerless snowball bell: 1728 native proper-hit rows, 68 real rays across 32 states, 33 exact registered sounds/32 facing packets, event-time reset and 50 cold-idle ticks, owned/malformed/veto/roster/sidecar/listener/opaque/recertification refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final List<Bell> bells;final String mode;
        Columns(Path dir,List<Bell> bells,String mode)throws IOException{this.dir=Files.createDirectories(dir);this.bells=bells;this.mode=mode;}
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
                var states=new LinkedHashMap<BlockPos,Integer>();for(var b:bells){
                    states.put(b.at,b.state());states.put(b.connection().move(b.at),STONE);
                    if(b.attach==3)states.put(b.connection().opposite().move(b.at),STONE);
                }
                if(mode.equals("listener"))states.put(new BlockPos(13,4,13),state("sculk_sensor"));
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<3;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL))for(var e:states.entrySet()){
                        var at=e.getKey();if(at.y()>>4==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){
                    var rows=new ArrayList<Tag>();bells.forEach(b->rows.add(row(b.at,mode.equals("opaque"))));
                    if(mode.equals("listener"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                            "x",new IntTag(13),"y",new IntTag(4),"z",new IntTag(13))));
                    f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");write(after);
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
