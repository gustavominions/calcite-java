package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;
import static calcite.runtime.StockPlayerWetGeometryTest.water;
import static calcite.runtime.StockPlayerWetGeometryTest.soundRow;

public final class StockPlayerFluidExitTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static int shape(int scene,boolean wet){
        int o=scene/3;return StockPlayerStaticGeometryTest.partial(o%2==0?41:o*10+5,wet);
    }
    static Vec3 feet(int col){return new Vec3(8.5-16*col,64.5,8.5);}
    static Vec3 initial(int scene){
        int o=scene/3;boolean x=o<2;double signed=o==1||o==3?-.9:.9;
        return new Vec3(x?signed:.9,.15,x?.9:signed);
    }
    static BlockPos blocker(int scene,int col){return scene/3<2?new BlockPos(8-16*col,65,10):new BlockPos(10-16*col,65,8);}
    static void route(LivePlayWorld world,int col,int scene,int turn)throws Exception{
        int start=-16*col,o=scene/3,blocker=scene%3;
        boolean xAxis=o<2,positive=o==0||o==2,wet=turn>=1&&turn<=3;
        int strip=turn<=1?(positive?11:5):(positive?9:7),partial=shape(scene,wet);
        for(int z=0;z<16;z++)for(int y=64;y<=67;y++)for(int x=0;x<16;x++){
            int k=xAxis?x:z;
            var at=new BlockPos(x+start,y,z);
            int value=y==64&&k==strip?partial:
                    wet&&(turn==1||y==64)&&x>=5&&x<=11&&z>=5&&z<=11?water(0):0;
            if((turn==2||turn==3)&&at.equals(blocker(scene,col)))value=blocker==1?(o%2==0?StockPlayerStaticGeometryTest.partial(40,false):StockPlayerStaticGeometryTest.STONE):blocker==2?water(0):0;
            if(world.state(at).orElseThrow()!=value)check(world.replace(at,value,3).isPresent(),"actual held fluid exit terrain");
        }
        world.flush();check(world.stablePassiveSupport(),"actual settled fluid exit terrain");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerFluidExitTest.class.getResourceAsStream("stock-player-fluid-exit-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-fluid-exit");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,splashes=0,swims=0,views=0,issued=0,underwater=0,wetSteps=0,drySteps=0,landings=0,lifts=0,exits=0,airRecovery=0,
                dryEntryParticles=0,wetExitSuppressed=0,shortExits=0,activeEntries=0,positive=0,blockedTerrain=0,blockedWater=0,retained=0;
        try{
            var store=new StockPlayerWetGeometryTest.Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluids);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int loads=store.original.loads;
                for(int scene=0;scene<12;scene++)for(int col=0;col<2;col++){
                    route(world,col,scene,0);
                    var at=feet(col);
                    var nbt=StockPlayerGroundTravelTest.saved(initial(scene),false);
                    float pitch=0;
                    var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var player=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(geometry),at,new AuthoritativeMovement.Angles(0,pitch),nbt);
                    var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    binding.beginOwnerTick();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var splashCursor=new StockPlayerRandom[]{null};
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"real current view");
                        random.snapshot(); // body cursor already returned
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"sound at actual source cut");
                        if(step.sound().contains("splash")){
                            check(movedViews.isEmpty(),"base splash before temporary view");
                            check(splashCursor[0]!=null&&random.snapshot().equals(splashCursor[0].snapshot()),
                                    "actual prior-dry particle cursor consumed before base SPLASH");
                        }
                        else check(step.sound().equals("minecraft:entity.player.swim")||step.sound().equals("minecraft:block.stone.step"),"ordinary wet/dry sound");
                        receipts.add(step);output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random,cells);
                    var drySeed=random.snapshot();var dry=vitals.environmentTick(1,player.snapshot(),level,inv,b->{throw new AssertionError();},source);
                    check(dry.isEmpty()&&random.snapshot().equals(drySeed)&&player.snapshot().position().equals(at)&&
                            player.knownDryServerEmission(),"actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    boolean previousWet=false,active=false;
                    for(int turn=1;turn<=4;turn++){
                        boolean wet=turn<=3,exiting=!wet&&previousWet;
                        if(turn==1||turn==2||turn==4){
                            route(world,col,scene,turn);
                            for(var c:cols)physical.put(c,store.raw(c));
                        }
                        boolean start=turn==1,stop=turn==4,attr=start||stop;
                        if(start)active=true;if(stop)active=false;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(active?1:2).varInt(0).toByteArray(),
                                binding,level,packet->{throw new AssertionError("settled owner sends dirty presentation");});
                        var support=player.snapshot().physics().supportingBlock();
                        var below=new BlockPos(support==null?(int)Math.floor(at.x()):support.x(),(int)Math.floor(at.y()-(double).2F),support==null?(int)Math.floor(at.z()):support.z());
                        int state=world.state(below).orElseThrow();
                        boolean particle=active&&!previousWet&&state!=0&&!StockPlayerWaterTravel.water(state);

                        if(wet&&!previousWet&&active){activeEntries++;if(particle)dryEntryParticles++;}
                        if(exiting&&active)wetExitSuppressed++;
                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();int oldAir=vitals.status().air();
                        splashCursor[0]=null;
                        if(wet&&!previousWet){
                            var expected=new StockPlayerRandom(random.snapshot());
                            if(particle){expected.nextDouble();expected.nextDouble();}
                            expected.nextFloat();expected.nextFloat();
                            for(int i=0,n=(int)Math.ceil(1F+before.profile().body().pose().width(1F)*20F)*5;i<n;i++)expected.nextDouble();
                            splashCursor[0]=expected;
                        }
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked damage");},source);
                        var after=player.snapshot();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&
                                fire(vitals)==-20&&vitals.fallDistance()==3.25&&vitals.health()==20,"actual wet shape body returned "+scene+" "+col+" "+turn+" before="+before.physics()+" after="+after.physics()+" known="+player.knownDryServerEmission());
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()
                                &&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no client authority change");
                        var pose=after.profile().body().pose();
                        int flags=(active?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        if(!before.physics().onGround()&&after.physics().onGround()){
                            landings++;
                        }

                        if(before.physics().onGround()&&!after.physics().onGround())lifts++;

                        if(exiting){
                            exits++;if(vitals.status().air()>oldAir)airRecovery++;
                            if(before.profile().body().pose()==PlayerPose.SWIMMING){
                                shortExits++;
                                check(after.profile().body().pose()==PlayerPose.STANDING&&!player.stockSwimPose(),"actual short wet body exits into ordinary standing");
                                if(!movedViews.isEmpty())check(movedViews.getFirst().profile().body().pose()==PlayerPose.SWIMMING,
                                        "actual old swim dimensions retained through temporary dry body");
                            }
                        }
                        boolean airChanged=vitals.status().air()!=oldAir,changedFlags=flags!=priorFlags,changedPose=pose.wireId()!=priorPose;
                        if(airChanged)underwater++;
                        boolean metadata=airChanged||changedFlags||changedPose;
                        check(packets.size()==(metadata?1:0)+(attr?1:0),"exact dirty presentation ordering "+scene+"/"+turn);
                        if(metadata){
                            var fields=new ArrayList<PlayEntityMetadata.Field>();
                            if(changedFlags)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)flags)));
                            if(airChanged)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,vitals.status().air())));
                            if(changedPose)fields.add(new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,pose.wireId())));
                            check(Arrays.equals(packets.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,fields))),"native flags/air/pose presentation");
                        }
                        if(attr){
                            var modifiers=active?List.of(new PlayAttributePackets.Modifier("minecraft:sprinting",(double).3F,PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)):
                                    List.<PlayAttributePackets.Modifier>of();
                            var attrs=new PlayAttributePackets.Attribute(26,(double).1F,modifiers);
                            check(Arrays.equals(packets.getLast(),PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(attrs)))),"real sprint attribute packet");
                        }
                        priorFlags=flags;priorPose=pose.wireId();
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"one body and snap");
                            temp=movedViews.getFirst().position();views+=2;

                        }
                        var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=3,"actual registered sound owner receipts");
                        String splash="-";var emitted=new ArrayList<String>();boolean stoneStep=false;
                        for(int i=0;i<sounds.size();i++){
                            String sound=soundRow(sounds.get(i),receipts.get(i));
                            if(receipts.get(i).sound().contains("splash")){splash=sound;splashes++;}
                            else{
                                emitted.add(sound);
                                if(receipts.get(i).sound().contains("stone.step"))stoneStep=true;else swims++;
                            }
                        }
                        String steps=emitted.isEmpty()?"-":(stoneStep?"minecraft:step":"minecraft:swim")+","+String.join(";",emitted);
                        if(stoneStep){if(!wet){drySteps++;check(emitted.size()==1,"dry step");}
                            else{wetSteps++;check(emitted.size()==2&&emitted.getFirst().startsWith("entity.player.swim"),"native wet STEP order");}}
                        var phys=after.physics();
                        boolean jumped=after.physics().horizontalCollision()&&pose==PlayerPose.SWIMMING&&v.y()==(double).3F;
                        if(turn==2){
                            check(before.profile().body().pose()==PlayerPose.SWIMMING&&phys.horizontalCollision()&&!phys.verticalCollision(),"actual previous short body and real lateral contact");
                            double vy=before.physics().velocity().y();if(Math.abs(vy)<.003)vy=0;vy=(vy+(0.0-vy)*.06)*(double).8F;
                            var probe=before.profile().body().pose().box(temp,1F).move(v.x(),vy+(double).6F-temp.y()+at.y(),v.z());
                            var obstacle=blocker(scene,col);var unit=new Aabb(obstacle.x(),obstacle.y(),obstacle.z(),obstacle.x()+1,obstacle.y()+1,obstacle.z()+1);
                            check(probe.intersects(unit)&&!PlayerPose.STANDING.box(temp,1F).intersects(unit),"actual candidate reaches separate ledge cell, ordinary final pose unaffected "+probe+" "+temp+" "+obstacle);
                            boolean hasCollider=false,hasLiquid=false;
                            for(int xx=(int)Math.floor(probe.minX());xx<=(int)Math.floor(probe.maxX());xx++)
                                for(int yy=(int)Math.floor(probe.minY());yy<=(int)Math.floor(probe.maxY());yy++)
                                    for(int zz=(int)Math.floor(probe.minZ());zz<=(int)Math.floor(probe.maxZ());zz++){
                                        var cell=new BlockPos(xx,yy,zz);int id=world.state(cell).orElseThrow();
                                        hasCollider|=ShapeCollision.meetsBlock(shapes.byState(id).move(xx,yy,zz),cell,probe);
                                        hasLiquid|=cells.fluid(id).id()!=cells.emptyFluid();
                                    }
                            check(hasCollider==(scene%3==1)&&hasLiquid==(scene%3==2),"actual distinct probe conditions, no guessed blocker");
                            if(scene%3==0){check(jumped,"positive actual jump-out");positive++;}
                            else if(scene%3==1){check(!jumped&&v.y()==vy,"actual neutral collider blocks exit");blockedTerrain++;}
                            else{check(!jumped&&v.y()==vy,"actual inclusive liquid blocks exit");blockedWater++;}
                        }
                        if(turn==3&&scene%3==0){
                            check(before.physics().velocity().y()==(double).3F&&temp.y()>at.y(),"actual jump motion retained into subsequent body");retained++;
                        }
                        String row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+vitals.status().air()+"\t"+random.snapshot().seed()+
                                "\t"+flags+"\t"+pose.wireId()+"\t"+particle+"\t"+
                                (player.stockSprintSeen()?bits(vitals.movementSpeed(inv.equipment())):"-")+"\t"+bits(vitals.fallDistance())+"\t"+phys.onGround()+"\t"+
                                phys.horizontalCollision()+"\t"+phys.verticalCollision()+"\t"+phys.verticalBelow()+"\t"+StockPlayerGroundTravelTest.bs(phys.supportingBlock())+
                                "\t"+splash+"\t"+steps+"\t"+pattern(level)+"\t"+pending(level)+"\t"+jumped;
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native water row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)(phys.onGround()?1:0)));
                        var uid=new UUID(3056,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var coldBody=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var coldVitals=new StockPlayVitals(cold);check(coldBody.snapshot().physics().velocity().equals(new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z()))&&
                                cold.children().get("Motion").equals(vec(v.x(),v.y(),v.z()))&&coldVitals.status().air()==vitals.status().air()
                                &&coldBody.snapshot().physics().onGround()==phys.onGround()
                                &&coldVitals.fallDistance()==3.25&&fire(coldVitals)==-20
                                &&coldBody.snapshot().profile().body().pose()==PlayerPose.STANDING&&!coldBody.stockSprintSeen()
                                &&!coldBody.stockSwimPose(),"actual cold source state; transient sprint/pose not invented from save");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual native UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expires");
                        player.beginServerTick();previousWet=wet;rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"held water terrain unchanged during source travel");
                    route(world,col,0,0);
                }
                check(positive==8&&blockedTerrain==8&&blockedWater==8&&retained==8,"real exit probe coverage");
                System.err.println("positive="+positive+" blockedTerrain="+blockedTerrain+" blockedWater="+blockedWater+" retained="+retained);
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==96&&splashes==24&&exits==24&&shortExits==24,"real ordinary fluid exits");
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native fluid exit body/cold states, "+activeEntries+" active dry-to-wet, "+
                dryEntryParticles+" drawn entry particle cuts, "+wetExitSuppressed+" active wet exits without particles, "+shortExits+" actual short-to-standing exits, "+
                splashes+" SPLASH, "+swims+" swim sounds, "+wetSteps+" wet STEP, "+drySteps+" dry STEP, "+exits+" exits, "+airRecovery+" air recoveries, "+views+" views, "+issued+" UNKNOWN receipts, "+positive+" genuine jump-outs, "+blockedTerrain+" collider blocked, "+blockedWater+" liquid blocked, "+retained+" retained subsequent body velocities");}
    }
}
