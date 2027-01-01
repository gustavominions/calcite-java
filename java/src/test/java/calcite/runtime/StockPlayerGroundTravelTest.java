package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;

public final class StockPlayerGroundTravelTest {
    static final String DIM="minecraft:overworld";
    static final double[][] VELOCITIES={{.9,-.125,.8},{-.85,0,-.8},{.5,-.35,0},{.002,-.003,.002},
            {.9,-.125,.8},{-.85,0,-.8},{.5,.125,0},{.002,.002,.002}};
    static CompoundTag saved(Vec3 v,boolean grounded){
        return new CompoundTag(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                "Motion",vec(v.x(),v.y(),v.z()),"OnGround",new ByteTag((byte)(grounded?1:0))));
    }
    static String bs(calcite.game.BlockPos b){return b==null?"-":b.x()+","+b.y()+","+b.z();}
    static String soundRow(LiveBlockPublications.Packet packet)throws Exception{
        check(packet.except()==1&&packet.radius()==16,"self-excluded source");
        check(LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"no sound to self");
        check(LiveBlockPublications.packetsFor(List.of(packet),2,(d,c,l)->true,(d,p,r)->true).size()==1,"one eligible sound");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(s.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:block.stone.step"))),"stone sound ID");
        return "block.stone.step,"+s.source().ordinal()+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+","+
                Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()))+","+s.position().eighthX()+","+s.position().eighthY()+","+
                s.position().eighthZ()+","+s.seed();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerGroundTravelTest.class.getResourceAsStream("stock-player-ground-travel-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-ground-travel");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,views=0,steps=0,issued=0;
        try{
            var store=new StockInsideReadOrderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                var images=new HashMap<ChunkPos,byte[]>();for(var c:cols){StockLocalBlockCommandOwnerTest.load(level,c);images.put(c,store.raw(c));}
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int loads=store.loads;
                for(int scene=0;scene<VELOCITIES.length;scene++)for(int col=0;col<2;col++){
                    boolean ground=scene<4;var at=new Vec3(col==0?8.5:-7.5,ground?64:75.25+col*.5,8.5);
                    var q=VELOCITIES[scene];var nbt=saved(new Vec3(q[0],q[1],q[2]),ground);
                    var body=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    level.enter(1,body.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);
                    var source=new StockPlayerTravel.Source(body,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"current held view");
                        movedViews.add(p);
                    },step->{
                        check(body.snapshot().position().equals(step.at()),"step after body_back/view");
                        check(level.ownsLocalRelativeStart(1,body.snapshot()),"step while source at temporary feet");
                        output.stockPlayerStoneStep(DIM,step.at(),step.entity(),seeds.getAsLong());
                    });
                    for(int turn=1;turn<=7;turn++){
                        movedViews.clear();level.clearResidentReadSlots();var before=body.snapshot();
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked event");},source);
                        var after=body.snapshot();var p=after.physics();var v=p.velocity();
                        check(packets.isEmpty()&&vitals.health()==20&&fire(vitals)==-20&&after.position().equals(at)&&vitals.fallDistance()==3.25,
                                "actual dry body returned unchanged feet/fall "+scene+" "+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&
                                after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()&&!after.awaitingTeleport(),"client authority untouched");
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"real body and snap views");
                            temp=movedViews.getFirst().position();views+=2;
                        }
                        var sounds=output.drain();check(sounds.size()<=1,"one native step");
                        String sound=sounds.isEmpty()?"-":soundRow(sounds.getFirst());if(!sounds.isEmpty())steps++;
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+bits(vitals.fallDistance())+"\t"+p.onGround()+"\t"+
                                p.horizontalCollision()+"\t"+p.verticalCollision()+"\t"+p.verticalBelow()+"\t"+bs(p.supportingBlock())+"\t"+sound+
                                "\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,
                                new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                        fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)(p.onGround()?1:0)));
                        var uid=new UUID(4083,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,
                                MovementShapeCatalog.builtin(),BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        check(restored.snapshot().physics().velocity().equals(v)&&restored.snapshot().physics().onGround()==p.onGround()
                                &&new StockPlayVitals(cold).fallDistance()==3.25,"physical cold body bits");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var request:asks){check(level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"actual UNKNOWN receipt");issued++;}
                        level.ageTickets(true);level.ageTickets(true);
                        for(var request:asks)check(!level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"UNKNOWN expires");
                        body.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                }
                // A real accepted nonzero client movement cannot guess
                // the native emission meter (client acceptance unchanged).
                var at=new Vec3(8.5,64,8.5);var player=body(level,at,saved(new Vec3(.9,-.125,.8),true));
                level.enter(1,player.snapshot());level.settleBetweenTicks();
                var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{},step->{});
                var accepted=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true)
                        .receive(PlayMovementPackets.write(new PlayMovementPackets.Position(8.55,64,8.5,1)));
                check(accepted.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED,"client accepted normally");
                level.moved(1,player.snapshot());level.clearResidentReadSlots();var old=player.snapshot();
                check(source.begin(1,old,level)==null&&player.snapshot().equals(old)&&level.pendingResidentReadRows().isEmpty(),"unknown client meter fenced");
                level.leave(1);level.settleBetweenTicks();
                // A due step with no sound owner cannot publish its body or
                // consume cache reads. Only the previously accepted first
                // nondue step remains.
                player=body(level,at,saved(new Vec3(.9,-.125,.8),true));level.enter(1,player.snapshot());level.settleBetweenTicks();
                var missing=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{});
                try(var first=missing.begin(1,player.snapshot(),level)){check(first!=null,"first nondue step");}
                level.settleBetweenTicks();level.clearResidentReadSlots();old=player.snapshot();
                check(missing.begin(1,old,level)==null&&player.snapshot().equals(old)&&level.pendingResidentReadRows().isEmpty(),"due step requires real sound owner");
                level.leave(1);level.settleBetweenTicks();
                for(var c:cols)check(Arrays.equals(images.get(c),store.raw(c)),"physical terrain byte unchanged");
                check(store.loads==loads,"no new terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==112&&steps>0&&views>0&&issued>0,"native witness count");
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native horizontal/ground body turns/cold files; "+steps+" actual self-excluded steps, "+views+" view publications, "+issued+" UNKNOWN receipts; client/step guards");}
    }
}
