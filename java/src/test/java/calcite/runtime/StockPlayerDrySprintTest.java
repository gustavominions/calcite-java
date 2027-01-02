package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;

public final class StockPlayerDrySprintTest {
    static final String DIM="minecraft:overworld";
    static final double[][] VELOCITIES={{6.85,.9,-.125,.8},{7.85,.9,-.125,.6},{8.85,.9,-.125,-.8},
            {9.85,.9,-.125,.5},{10.15,-.85,0,-.8},{11.05,-.85,-.35,.8},
            {8.05,-.85,-.003,.5},{9.05,-.85,-.125,-.7},{7.95,.8,.2,.75},{8.05,-.4,-.03,-.5}};
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    static final int[] FLOORS=Arrays.stream(new String[]{"stone","ice","packed_ice","blue_ice",
            "packed_ice_bricks","chiseled_packed_ice"}).mapToInt(StockPlayerDrySprintTest::state).toArray();
    static int floor(int x){return FLOORS[(x&15)%6];}
    static int floor(Vec3 p,calcite.game.BlockPos support){return floor(support==null?(int)Math.floor(p.x()):support.x());}
    static void seed(StockInsideReadOrderTest.Store store,List<ChunkPos> cols)throws Exception{
        // Real physical mixed Anvil first, then independent ordinary FULL reopening.
        for(var c:cols){
            var generated=store.load(c).orElseThrow().document();
            var section=generated.section(3).orElseThrow();
            var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)palette.set(x,15,z,floor(x));
            // A physical brittle-ice refusal at a separate held position.
            if(c.equals(new ChunkPos(0,0)))palette.set(8,15,3,state("brittle_ice"));
            var mixed=generated.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
            try(var f=AnvilRegionFile.open(store.dir,c.regionX(),c.regionZ(),true)){mixed.writeTo(f,AnvilCompression.DEFLATE,2);}
        }
    }
    static CompoundTag saved(Vec3 v,boolean grounded){
        return new CompoundTag(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                "Motion",vec(v.x(),v.y(),v.z()),"OnGround",new ByteTag((byte)(grounded?1:0))));
    }
    static String bs(calcite.game.BlockPos b){return b==null?"-":b.x()+","+b.y()+","+b.z();}
    static String soundRow(LiveBlockPublications.Packet packet,StockPlayerTravel.Step receipt,int surface)throws Exception{
        check(packet.except()==1&&packet.radius()==16,"self-excluded source");
        check(LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"no sound to self");
        check(LiveBlockPublications.packetsFor(List.of(packet),2,(d,c,l)->true,(d,p,r)->true).size()==1,"one eligible sound");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(s.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(receipt.sound()))),"material sound ID");
        return surface+","+receipt.sound().substring("minecraft:".length())+","+s.source().ordinal()+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+","+
                Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()))+","+s.position().eighthX()+","+s.position().eighthY()+","+
                s.position().eighthZ()+","+s.seed();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerDrySprintTest.class.getResourceAsStream("stock-player-dry-sprint-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-dry-sprint");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,views=0,steps=0,issued=0,transitions=0,particles=0,clearSprint=0,controls=0;var materials=new HashSet<String>();
        try{
            var store=new StockInsideReadOrderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                seed(store,cols);
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                var images=new HashMap<ChunkPos,byte[]>();for(var c:cols){StockLocalBlockCommandOwnerTest.load(level,c);images.put(c,store.raw(c));}
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var shapes=MovementShapeCatalog.builtin();
                var fluidWorld=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(calcite.game.BlockPos p,int n){throw new AssertionError();}
                    public void event(calcite.game.BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(calcite.game.BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(calcite.game.BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var fluids=new LiveFluidCurrents(world,fluidWorld);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int loads=store.loads;
                for(int scene=0;scene<VELOCITIES.length;scene++)for(int col=0;col<2;col++){
                    boolean ground=scene<8;
                    var q=VELOCITIES[scene];var at=new Vec3(q[0]-16*col,ground?64:75.25,8.5);var nbt=saved(new Vec3(q[1],q[2],q[3]),ground);
                    var body=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    level.enter(1,body.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var wire=new PlayMotionBinding(body,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    var expectedRandom=new StockPlayerRandom(random.snapshot());
                    var source=new StockPlayerTravel.Source(body,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"current held view");
                        check(random.snapshot().equals(expectedRandom.snapshot()),"native particle owner and body cursor returned before moved_from");
                        movedViews.add(p);
                    },step->{
                        check(body.snapshot().position().equals(step.at()),"step after body_back/view");
                        check(level.ownsLocalRelativeStart(1,body.snapshot()),"step while source at temporary feet");
                        receipts.add(step);output.stockPlayerGroundStep(DIM,step.at(),step.entity(),step.sound(),seeds.getAsLong());
                    },random,fluids);
                    var predecessor=vitals.environmentTick(1,body.snapshot(),level,inv,b->{throw new AssertionError();},source);
                    check(predecessor.isEmpty()&&body.knownDryServerEmission()&&random.snapshot().equals(expectedRandom.snapshot())&&receipts.isEmpty(),
                            "actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    int priorFlags=0;
                    for(int turn=1;turn<=9;turn++){
                        boolean active=turn==1||turn==2||turn==3||turn==6||turn==7;
                        int[] actions=switch(turn){case 1,2,6->new int[]{1};case 4,8,9->new int[]{2};case 5->new int[]{1,2};default->new int[0];};
                        for(int action:actions)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(action).varInt(0).toByteArray(),
                                wire,level,packet->{throw new AssertionError("settled source owns dirty data");});
                        boolean particle=active&&ground;
                        if(particle){expectedRandom.nextDouble();expectedRandom.nextDouble();particles++;}
                        if(active&&!ground)clearSprint++;

                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=body.snapshot();
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked event");},source);
                        var after=body.snapshot();var p=after.physics();var v=p.velocity();
                        check(random.snapshot().equals(expectedRandom.snapshot()),"same native private cursor after actual particle and dry body");
                        int flags=active?8:0;
                        boolean flagDirty=flags!=priorFlags||turn==5;
                        boolean attr=turn==1||turn==2||turn==4||turn==5||turn==6||turn==8;
                        check(packets.size()==(flagDirty?1:0)+(attr?1:0),"same dirty flags and speed receipt");
                        if(flagDirty)check(Arrays.equals(packets.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(
                                new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)flags)))))),"native sprint metadata");
                        if(attr){
                            var mods=active?List.of(new PlayAttributePackets.Modifier("minecraft:sprinting",(double).3F,
                                    PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)):List.<PlayAttributePackets.Modifier>of();
                            check(Arrays.equals(packets.getLast(),PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(
                                    new PlayAttributePackets.Attribute(26,(double).1F,mods))))),"native sprint modifier replacement/removal");
                        }
                        priorFlags=flags;
                        double speed=vitals.movementSpeed(inv.equipment());
                        check(body.knownDryServerEmission()&&random.precise()&&vitals.health()==20&&fire(vitals)==-20&&after.position().equals(at)&&vitals.fallDistance()==3.25,
                                "actual dry body returned unchanged feet/fall "+scene+" "+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&
                                after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()&&!after.awaitingTeleport(),"client authority untouched");
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"real body and snap views");
                            temp=movedViews.getFirst().position();views+=2;
                        }
                        var sounds=output.drain();check(sounds.size()<=1,"one native step");
                        int entering=ground?floor(at,before.physics().supportingBlock()):0;int stepped=ground?floor(temp,p.supportingBlock()):0;
                        check(sounds.size()==receipts.size(),"actual sound and receipt count");
                        String sound=sounds.isEmpty()?"-":soundRow(sounds.getFirst(),receipts.getFirst(),stepped);
                        if(!sounds.isEmpty()){steps++;materials.add(receipts.getFirst().sound());if(entering!=stepped)transitions++;}
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+bits(vitals.fallDistance())+"\t"+p.onGround()+"\t"+
                                p.horizontalCollision()+"\t"+p.verticalCollision()+"\t"+p.verticalBelow()+"\t"+bs(p.supportingBlock())+"\t"+entering+"\t"+random.snapshot().seed()+"\t"+particle+"\t"+flags+"\t"+bits(speed)+"\t"+sound+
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
                                &&new StockPlayVitals(cold).fallDistance()==3.25&&!restored.stockSprintSeen()&&!restored.stockSwimPose(),"physical cold body bits, no guessed transient sprint");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var request:asks){check(level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"actual UNKNOWN receipt");issued++;}
                        level.ageTickets(true);level.ageTickets(true);
                        for(var request:asks)check(!level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"UNKNOWN expires");
                        body.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                }
                // Initial unknown sprint and unproved private cursor
                // are real refusals, not permission to invent a draw.
                for(int guard=0;guard<3;guard++){
                    var at=new Vec3(7.95,64,8.5);
                    var initial=saved(new Vec3(.9,-.125,.8),true);
                    var player=body(level,at,initial);var vitals=new StockPlayVitals(initial);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(100+guard).state());
                    var wire=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true,guard==2);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),ignored->{},step->{throw new AssertionError("unproved source sound");},random,fluids);
                    if(guard!=0){
                        vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);
                        check(player.knownDryServerEmission(),"actual dry predecessor");
                        if(guard==1)random.unproved();
                        else{
                            wire.receiveOnFootInput(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT)));
                            check(player.stockShift(),"existing admitted raw shift");
                        }
                        level.settleBetweenTicks();
                    }
                    commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),
                            wire,level,ignored->{throw new AssertionError("not settled");});
                    var old=player.snapshot();var seed=random.snapshot();
                    vitals.environmentTick(1,old,level,inv,ignored->{},source);
                    check(player.snapshot().equals(old)&&random.snapshot().equals(seed)&&!player.knownDryServerEmission(),
                            "initial/RNG/shift sprint source refusal "+guard);
                    controls++;level.leave(1);level.settleBetweenTicks();
                }
                // An actual accepted client position during a positive
                // sprint remains accepted. Its unrepresented native
                // client emission retires only this exact source.
                {
                    var at=new Vec3(7.95,64,8.5);var fields=new LinkedHashMap<>(saved(new Vec3(.7,-.125,0),true).children());
                    fields.put("fall_distance",new DoubleTag(0));var initial=new CompoundTag(fields);
                    var player=body(level,at,initial);var vitals=new StockPlayVitals(initial);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(177).state());
                    var wire=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);var sounds=new ArrayList<StockPlayerTravel.Step>();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),ignored->{},sounds::add,random,fluids);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);level.settleBetweenTicks();
                    commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),
                            wire,level,ignored->{throw new AssertionError("not settled");});
                    var seedBefore=random.snapshot();
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);level.settleBetweenTicks();
                    check(player.knownDryServerEmission()&&!random.snapshot().equals(seedBefore),"actual positive source before movement control");
                    wire.beginOwnerTick();var before=player.snapshot().position();
                    var moved=wire.receive(new PlayMovementPackets.Position(at.x()+.125,at.y(),at.z(),1));
                    check(moved.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&!player.knownDryServerEmission(),
                            "accepted existing movement still unchanged; only proof retires");
                    level.moved(1,moved.snapshot());
                    vitals.environmentMove(1,moved.snapshot(),before,level,fluids,inv);
                    level.settleBetweenTicks();var prior=player.snapshot();var seed=random.snapshot();sounds.clear();
                    vitals.environmentTick(1,prior,level,inv,ignored->{},source);
                    check(player.snapshot().equals(prior)&&random.snapshot().equals(seed)&&sounds.isEmpty(),
                            "client motion does not allow guessed subsequent sprint particle");
                    controls++;level.leave(1);level.settleBetweenTicks();
                }
                for(var c:cols)check(Arrays.equals(images.get(c),store.raw(c)),"physical terrain byte unchanged");
                check(store.loads==loads,"no new terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==180&&particles==80&&clearSprint==20&&controls==4&&steps>0&&views>0&&issued>0&&transitions>0&&materials.size()>=3,"native witness count "+steps+"/"+transitions+"/"+materials);
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native dry sprint body turns/cold files, "+particles+" two-double particles, "+clearSprint+" clear-air sprint turns, "+controls+" refusals; "+steps+" actual self-excluded steps ("+materials.size()+" sound types; "+transitions+" entry/exit material changes), "+views+" view publications, "+issued+" UNKNOWN receipts; input and cursor guards");}
    }
}
