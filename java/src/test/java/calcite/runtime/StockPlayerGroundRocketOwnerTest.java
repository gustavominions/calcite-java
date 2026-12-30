package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Actual existing UseItemOn ingress, precise held root, native wire and
 * physical birth/isolated ordinary flight, no new projectile admission. */
public final class StockPlayerGroundRocketOwnerTest {
    private static final UUID PLAYER=new UUID(63,889);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos CLICK=new BlockPos(8,80,8);
    private static final Vec3 FEET=new Vec3(5.5,80.5,8.5),ZERO=new Vec3(0,0,0);
    private static final int ROCKET=StockItemData.id("minecraft:firework_rocket");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static Snapshot motion(Mode mode,boolean gliding){
        var body=gliding?new Body(PlayerPose.FALL_FLYING,1,.6F,false,true,false,false,0,.08,true):Body.PLAYER;
        return new Snapshot(new Physics(FEET,ZERO,true,false,false,false,null,false),new Angles(0,0),
                new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,body),FEET,FEET,ZERO,0,0,0,false,0,true,false);
    }
    private static Stack rocket(int count,int flight){return new Stack(ROCKET,count,flight==1?List.of():List.of(new Change(Component.FIREWORKS,new Fireworks(flight,List.of()))));}
    private static byte[] click(int face,int sequence){
        return PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,CLICK.pack(),face,
                face==4?0F:face==5?1F:.375F,face==0?0F:face==1?1F:.5F,face==2?0F:face==3?1F:.625F,false,false,sequence));
    }
    private static String name(byte[] packet)throws IOException{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
    }
    private record Scene(LiveItemEntities items,ItemEntityAnvil disk,LiveFireworkTracker tracker,
                         java.util.function.LongSupplier seed,AtomicInteger ids){}
    private static Scene owner(Path root,LiveItemPhysics physics,int initial)throws Exception{
        var disk=new ItemEntityAnvil(root);var ids=new AtomicInteger(initial);var items=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
        var soundCounter=new AtomicLong();java.util.function.LongSupplier seeds=()->RegionCounters.mix(soundCounter.addAndGet(RegionCounters.GOLDEN));
        items.bindStockGroundRocketSounds(seeds);
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)items.activate(new ChunkPos(x,z));
        return new Scene(items,disk,new LiveFireworkTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:firework_rocket")),seeds,ids);
    }
    private record Shot(LiveFireworks.View rocket,List<byte[]> packets,long seed,int remaining){}
    private static Shot use(Scene scene,LivePlayWorld play,LiveBlockUpdates blocks,TicketedStockLevel level,int face,int flight,int count,
                            Mode mode,boolean gliding,boolean protect,int sequence)throws Exception{
        var current=motion(mode,gliding);
        var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();inv.withMode(()->mode);
        var stats=new PlayerStatistics(false);inv.bindStatistics(stats);var held=rocket(count,flight);
        inv.inventory().setMenuSlot(36,held);
        var output=new ArrayList<byte[]>();var swings=new ArrayList<PlayerBlockUse.Hand>();
        int before=scene.items().fireworkViews().size(),next=scene.ids().get();
        var input=new LiveBlockUseIngress(play,blocks,inv,()->current,()->false,-64,320,
                p->true,p->protect,box->true,ignored->{},scene.items(),false,MovementShapeCatalog.builtin(),PLAYER);
        input.withPlayerEntity(1);
        input.withStockGroundRocket(()->Set.of(PLAYER),(shot,send)->{
            try{scene.tracker().pairStockLaunch(shot,current.position(),2,c->true,level::entitiesListed,1,0).forEach(send);}
            catch(IOException e){throw new UncheckedIOException(e);}
        },swings::add);
        input.receive(click(face,sequence),output::add,c->true);
        var rest=inv.held();int remaining=rest==null?0:rest.count();
        if(gliding||protect){
            eq(before,scene.items().fireworkViews().size());eq(next,scene.ids().get());eq(count,remaining);
            eq(0,stats.value("minecraft:used","minecraft:firework_rocket"));eq(List.of(),swings);return null;
        }
        eq(before+1,scene.items().fireworkViews().size());var r=scene.items().fireworkViews().getLast();
        eq(true,r.nativeLaunch());eq(held,r.stack());eq(PLAYER,r.owner());eq(next+1,r.entity());
        eq(mode==Mode.CREATIVE?count:count-1,remaining);eq(1,stats.value("minecraft:used","minecraft:firework_rocket"));
        eq(List.of(PlayerBlockUse.Hand.MAIN),swings);
        var pairing=output.subList(0,4);
        eq(List.of("bundle_delimiter","add_entity","set_entity_data","bundle_delimiter"),pairing.stream().map(p->{try{return name(p);}catch(IOException e){throw new UncheckedIOException(e);}}).toList());
        eq(List.of(),scene.tracker().refresh(scene.items().fireworkViews(),scene.items().fireworkEvents(),current.position(),2,c->true,level::entitiesListed,id->1));
        eq(List.of(),scene.items().fireworkEvents());
        return new Shot(r,List.copyOf(pairing),scene.items().bodyRandomState(r.uuid()).orElseThrow().seed(),remaining);
    }
    private static CompoundTag physical(ItemEntityAnvil disk,UUID id)throws Exception{
        return disk.read(CENTER).entities().stream().filter(r->id.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void field(DataOutputStream out,byte[] bytes)throws IOException{out.writeInt(bytes.length);out.write(bytes);}
    private static void births(Path root,LiveItemPhysics physics,LivePlayWorld play,LiveBlockUpdates blocks,TicketedStockLevel level,List<String> reference)throws Exception{
        var scene=owner(root,physics,1);use(scene,play,blocks,level,1,1,7,Mode.SURVIVAL,true,false,0);
        use(scene,play,blocks,level,1,1,7,Mode.SURVIVAL,false,true,1);
        var shots=new ArrayList<Shot>();
        for(int face=0;face<6;face++)for(int flight=1;flight<=3;flight++)for(boolean creative:List.of(false,true)){
            int i=shots.size();shots.add(use(scene,play,blocks,level,face,flight,new int[]{1,7,64}[i%3],
                    creative?Mode.CREATIVE:Mode.SURVIVAL,false,false,2+i));
        }
        var colored=new Stack(ROCKET,1,List.of(new Change(Component.FIREWORKS,new Fireworks(1,List.of(
                new FireworkExplosion(FireworkShape.SMALL_BALL,List.of(0xffffff),List.of(),false,false))))));
        eq(Optional.empty(),scene.items().launchStockGroundRocket(PLAYER,colored,new Vec3(8.5,81.15,8.5),motion(Mode.SURVIVAL,false),Set.of(PLAYER)));
        scene.items().flush(1,()->{});
        eq(36,scene.disk().read(CENTER).entities().size());
        var all=new ByteArrayOutputStream();var rows=reference.stream().filter(l->l.startsWith("row\t")).toList();
        for(int i=0;i<shots.size();i++){
            var shot=shots.get(i);var b=new ByteArrayOutputStream();var out=new DataOutputStream(b);
            for(var packet:shot.packets())field(out,packet);
            field(out,NbtCodec.writeNetwork(physical(scene.disk(),shot.rocket().uuid())));
            out.writeLong(shot.seed());out.writeInt(shot.remaining());
            byte[] data=b.toByteArray();String got="row\t"+i+"\t"+data.length+"\t"+sha(data);
            if(!got.equals(rows.get(i))&&i==0)System.err.println("got first "+HexFormat.of().formatHex(data)+" expected "+reference.stream().filter(l->l.startsWith("first\t")).findFirst().orElseThrow());
            eq(rows.get(i),got);all.write(data);
        }
        byte[] raw=all.toByteArray();eq(reference.stream().filter(l->l.startsWith("birth\t")).findFirst().orElseThrow(),"birth\t36\t"+raw.length+"\t"+sha(raw));
        var cold=owner(root,physics,1);eq(36,cold.items().fireworkViews().size());
        for(var v:cold.items().fireworkViews()){
            var before=shots.stream().filter(s->s.rocket().uuid().equals(v.uuid())).findFirst().orElseThrow().rocket();
            eq(before.stack(),v.stack());eq(before.position(),v.position());eq(before.velocity(),v.velocity());eq(PLAYER,v.owner());
        }
        System.out.println("36 actual held six-face plain stock launches: 144 exact immediate native packet bodies + complete native NBT, physical cold whole-stack roots; gliding/protection and colored native-lane refuse");
    }
    private static void flight(Path root,LiveItemPhysics physics,LivePlayWorld play,LiveBlockUpdates blocks,TicketedStockLevel level,List<String> reference)throws Exception{
        var scene=owner(root,physics,0);var shot=use(scene,play,blocks,level,1,1,7,Mode.SURVIVAL,false,false,1);
        var ticks=reference.stream().filter(l->l.startsWith("tick\t")).map(l->l.split("\t")).toList();
        var sound=reference.stream().filter(l->l.startsWith("sound\t")).findFirst().orElseThrow().split("\t")[1];
        boolean heard=false;int last=0;
        for(var row:ticks){
            int turn=Integer.parseInt(row[1]);boolean burst=Boolean.parseBoolean(row[2]);last=turn;
            scene.items().followSnowballs(PLAYER,1,motion(Mode.SURVIVAL,false),-1,-1);
            scene.items().tick(List.of(CENTER),turn,2);scene.items().flush(turn,()->{});
            var packets=scene.tracker().refresh(scene.items().fireworkViews(),scene.items().fireworkEvents(),FEET,2,c->true,level::entitiesListed,id->1);
            for(var packet:packets)if(name(packet).equals("sound")){
                var bytes=new ByteArrayOutputStream();field(new DataOutputStream(bytes),packet);
                eq(sound,HexFormat.of().formatHex(bytes.toByteArray()));eq(false,heard);heard=true;
            }
            if(burst){
                eq(List.of(),scene.items().fireworkViews());eq(List.of(),scene.disk().read(CENTER).entities());
                eq(true,packets.stream().anyMatch(p->Arrays.equals(p,PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(shot.rocket().entity(),(byte)17)))));
            }else{
                var saved=physical(scene.disk(),shot.rocket().uuid());
                byte[] bytes=NbtCodec.writeNetwork(saved);
                eq(Integer.parseInt(row[4]),bytes.length);eq(row[5],sha(bytes));
                eq(Long.parseLong(row[3]),scene.items().bodyRandomState(shot.rocket().uuid()).orElseThrow().seed());
            }
        }
        eq(true,heard);eq(2,scene.items().fireworkEvents().size());
        System.out.println("actual isolated dry stock flight "+last+" turns, complete native physical frame hashes, one shared registered sound and expiry event 17, no duplicate after pairing");
    }
    public static void main(String[] args)throws Exception{
        var reference=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-player-ground-rocket-native.tsv"));
        var tmp=Files.createTempDirectory("stock-player-ground-rocket");
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(CENTER)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var updates=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
            int stone=R.blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(CENTER).orElseThrow().world();cells.setBlock(8,80,8,stone);
            births(tmp.resolve("births"),physics,play,updates,level,reference);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,80,z,stone);
            flight(tmp.resolve("flight"),physics,play,updates,level,reference);
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
