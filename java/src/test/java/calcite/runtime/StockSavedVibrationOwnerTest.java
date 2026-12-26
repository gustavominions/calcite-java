package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual held block-entity turn and physical Anvil reopen for canonical stock saved vibrations. */
public final class StockSavedVibrationOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos POS=new BlockPos(8,6,8);
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor",CAL="calibrated_sculk_sensor";
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:projectile_land"),
        "distance",new FloatTag(3),"pos",new ListTag(6,List.of(new DoubleTag(5.5),new DoubleTag(6.5),new DoubleTag(8.5))),
        "source",new IntArrayTag(new int[]{1,2,3,4}),"projectile_owner",new IntArrayTag(new int[]{5,6,7,8})));
    private static final CompoundTag STEP=new CompoundTag(Map.of("game_event",new StringTag("minecraft:step"),
        "distance",new FloatTag(2),"pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag FAR_EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:projectile_land"),
        "distance",new FloatTag(12),"pos",new ListTag(6,List.of(new DoubleTag(-3.5),new DoubleTag(6.5),new DoubleTag(8.5))),
        "source",new IntArrayTag(new int[]{1,2,3,4}),"projectile_owner",new IntArrayTag(new int[]{5,6,7,8})));
    private static final CompoundTag FAR_STEP=new CompoundTag(Map.of("game_event",new StringTag("minecraft:step"),
        "distance",new FloatTag(16),"pos",new ListTag(6,List.of(new DoubleTag(-7.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
    private static final CompoundTag EMPTY=listener(null,0,null,-1);
    // Pinned source-format packet bodies from tools/reference/stock_saved_vibration_wire.py.
    private static final Map<Integer,String> PARTICLE=Map.of(
        16,"313b000000020000008006100000c01e000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100",
        3,"313b0000000200000080060300004016000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100",
        2,"313b000000020000008006020000401a000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100",
        1,"313b000000020000008006010000401e000000000000401a00000000000040210000000000000000000000000000000000000000000000000000000000000100");
    private static final List<String> SOUND=List.of(
        "78e007040000004400000034000000443f8000003f59999ae220a8397b1dcdaf",
        "78e107040000004400000034000000443f8000003f7333346e789e6aa1b965f4");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String id,String... kv){
        var p=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)p.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(p))));
    }
    private static int sense(String phase,int power,boolean wet){
        return state(SENSOR,"sculk_sensor_phase",phase,"power",""+power,"waterlogged",""+wet);
    }
    private static int sense(boolean calibrated,String phase,int power,boolean wet){
        return calibrated?state(CAL,"sculk_sensor_phase",phase,"power",""+power,"waterlogged",""+wet,"facing","west"):sense(phase,power,wet);
    }
    private static CompoundTag listener(CompoundTag current,int delay,CompoundTag next,long time){
        var selector=new LinkedHashMap<String,Tag>();if(next!=null)selector.put("event",next);selector.put("tick",new LongTag(time));
        var data=new LinkedHashMap<String,Tag>();if(current!=null)data.put("event",current);
        data.put("selector",new CompoundTag(selector));data.put("event_delay",new IntTag(delay));return new CompoundTag(data);
    }
    private static CompoundTag row(boolean calibrated,CompoundTag listener,int freq){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(calibrated?CAL:SENSOR)),"x",new IntTag(POS.x()),"y",new IntTag(POS.y()),"z",new IntTag(POS.z()),
            "last_vibration_frequency",new IntTag(freq),"listener",listener));
    }
    private static void receipt(LivePlayWorld world,boolean calibrated,CompoundTag listener,int freq,int state){
        check(world.state(POS).orElseThrow()==state,"state "+R.commandText(world.state(POS).orElseThrow()));
        check(world.blockEntity(POS).orElseThrow().equals(row(calibrated,listener,freq)),"held exact listener "+world.blockEntity(POS));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        if(args.length==1&&args[0].equals("--note-reference")){noteReference();return;}
        if(args.length==1&&args[0].equals("--gate-reference")){gateReference();return;}
        if(args.length==1&&args[0].equals("--button-reference")){buttonReference();return;}
        if(args.length==1&&args[0].equals("--note-tags")){
            for(int i=0;i<R.blockTypeCount();i++){String name=R.blockName(i);if(LiveSavedVibrations.occludingStockBlock(name))System.out.println(name);}
            return;
        }
        run("dry",sense("inactive",0,false),listener(EVENT,3,null,-1),true,false);
        run("wet",sense("inactive",0,true),listener(null,0,STEP,0),true,false);
        run("busy",sense("cooldown",0,false),listener(EVENT,1,null,-1),true,false);
        run("edge",sense("inactive",0,false),listener(EVENT,1,null,-1),false,false);
        run("resonator",sense("inactive",0,false),listener(EVENT,1,null,-1),true,true);
        run("calDry",sense(true,"inactive",0,false),listener(FAR_EVENT,3,null,-1),true,false);
        run("calWet",sense(true,"inactive",0,true),listener(null,0,FAR_STEP,0),true,false);
        run("ordinaryBounds",sense("inactive",0,false),listener(FAR_EVENT,3,null,-1),true,false);
        var tooFar=new LinkedHashMap<>(FAR_STEP.children());tooFar.put("distance",new FloatTag(17));tooFar.put("pos",new ListTag(6,List.of(new DoubleTag(-8.5),new DoubleTag(6.5),new DoubleTag(8.5))));
        run("calBounds",sense(true,"inactive",0,false),listener(new CompoundTag(tooFar),1,null,-1),true,false);
        run("calDuplicate",sense(true,"inactive",0,false),listener(FAR_EVENT,1,null,-1),true,false);
        poweredNote();
        poweredGate();
        releasedStoneButton("stone_button");
        releasedStoneButton("polished_blackstone_button");
        poweredTrapdoor(false);
        poweredTrapdoor(true);
        poweredDoor(false);
        poweredDoor(true);
        System.out.println("saved sculk listener: 18 physical held fixtures, 30 particle receipts, exact current/selector countdown, cold reload, active/cooldown/inactive queues, wet/no-audience/no-neighbor and resonator bounds");
    }
    private static void reference(){
        for(String id:"block_activate block_attach block_change block_close block_deactivate block_destroy block_detach block_open block_place bounce container_close container_open drink eat elytra_glide entity_damage entity_die entity_dismount entity_interact entity_mount entity_place entity_action equip explode flap fluid_pickup fluid_place hit_ground instrument_play item_interact_finish item_interact_start jukebox_play jukebox_stop_play lightning_strike note_block_play prime_fuse projectile_land projectile_shoot sculk_sensor_tendrils_clicking shear shriek splash step swim teleport unequip resonate_1 resonate_2 resonate_3 resonate_4 resonate_5 resonate_6 resonate_7 resonate_8 resonate_9 resonate_10 resonate_11 resonate_12 resonate_13 resonate_14 resonate_15".split(" "))System.out.println("F|"+id+"|"+LiveGameEvents.frequency("minecraft:"+id));
        for(int x:new int[]{-30,8})for(int dx=-8;dx<9;dx++)for(int dy=-4;dy<5;dy++)for(int dz:new int[]{-2,0,2}){
            var v=new calcite.game.Vec3(x+dx+.125,6+dy+.75,8+dz+.875);
            System.out.println("P|"+x+"|"+dx+"|"+dy+"|"+dz+"|"+LiveSavedVibrations.receivedPower(v,new BlockPos(x,6,8)));
        }
        for(int x:new int[]{-30,8})for(int dx=-16;dx<17;dx++)for(int dy=-4;dy<5;dy++)for(int dz:new int[]{-2,0,2}){
            var v=new calcite.game.Vec3(x+dx+.125,6+dy+.75,8+dz+.875);
            System.out.println("C|"+x+"|"+dx+"|"+dy+"|"+dz+"|"+LiveSavedVibrations.receivedPower(v,new BlockPos(x,6,8),true));
        }
        for(int delay=0;delay<9;delay++)System.out.println("D|"+delay+"|"+LiveSavedVibrations.countDown(delay));
        long[] ticks={-1,0,1,9,Long.MAX_VALUE-1,Long.MAX_VALUE};
        for(long tick:ticks)for(long now:ticks)System.out.println("S|"+tick+"|"+now+"|"+(LiveSavedVibrations.chosenBy(tick,now)?1:0));
    }
    private static void run(String mode,int initial,CompoundTag listener,boolean adjacent,boolean resonator)throws Exception {
        boolean calibrated=mode.startsWith("cal"),dry=mode.equals("dry")||mode.equals("calDry"),wet=mode.equals("wet")||mode.equals("calWet");
        var event=calibrated?FAR_EVENT:EVENT;var step=calibrated?FAR_STEP:STEP;
        int power=calibrated?4:10,wetPower=calibrated?1:12,travel=calibrated?16:2,duration=calibrated?10:30;
        var dir=Files.createTempDirectory("saved-vibration");var disk=new Columns(dir,initial,listener,resonator,calibrated,mode.equals("calDuplicate"));var age=new AtomicLong(0);
        var particles=new ArrayList<PlayParticlePackets.Update>();var sounds=new ArrayList<String>();var draws=new AtomicInteger();
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected draw");}
            public float nextFloat(){return switch(draws.getAndIncrement()){case 0->.25f;case 1->.75f;default->throw new AssertionError("unexpected float draw");};}
        };
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                check(dimension.equals(DIM),"dimension");var decoded=PlayParticlePackets.decode(packet);
                check(decoded.particle().type()==PlayParticlePackets.Type.VIBRATION&&!decoded.overrideLimiter()&&!decoded.alwaysShow()
                      &&decoded.count()==1&&decoded.x()==at.x()&&decoded.y()==at.y()&&decoded.z()==at.z()
                      &&decoded.randomization()==PlayParticlePackets.Randomization.DEFAULT&&decoded.xDist()==0&&decoded.yDist()==0&&decoded.zDist()==0
                      &&decoded.xMaxSpeed()==0&&decoded.yMaxSpeed()==0&&decoded.zMaxSpeed()==0,"exact vibration packet");
                var options=(PlayParticlePackets.BlockVibration)decoded.particle().options();
                check(options.target().equals(new calcite.world.BlockPos(POS.x(),POS.y(),POS.z())),"target");
                check(HexFormat.of().formatHex(packet).equals(PARTICLE.get(options.arrivalTicks())),"source-format particle bytes");
                particles.add(decoded);return !wet||particles.size()>1;
            }catch(IOException e){throw new AssertionError(e);}
        });
        try{
            for(int pass=0;pass<(dry?3:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,adjacent?31:32))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;check(wref[0].updateFlags()==3,"native flags");bref[0].changed(e,3);
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){
                            check(p.equals(POS)&&vol==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits((sounds.isEmpty()?.25f:.75f)*.2f+.8f),"native pitch");
                            sounds.add(id);pubs.stockBlockSound(DIM,p,id,vol,pitch,seeds.getAsLong());
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,atPos,ticks)->pubs.vibration(DIM,at,atPos,ticks));
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"center ticks");
                    check(level.blocksTicking(new ChunkPos(1,1))==adjacent,"native diagonal gate "+mode);
                    if(dry){
                        if(pass==0){
                            turn(sim,age);receipt(world,calibrated,listener(event,2,null,-1),3,initial);particle(particles,0,5.5,3);
                        }else if(pass==1){
                            receipt(world,calibrated,listener(event,2,null,-1),3,initial);turn(sim,age);receipt(world,calibrated,listener(event,1,null,-1),3,initial);particle(particles,1,6.5,2);
                            turn(sim,age);receipt(world,calibrated,EMPTY,2,sense(calibrated,"active",power,false));
                            var active=world.state(POS).orElseThrow();for(var side:Direction.values()){
                                check(blocks.weak(active,POS,side,true)==(calibrated&&side==Direction.WEST?0:power),"weak");check(blocks.strong(active,POS,side,true)==(side==Direction.UP?power:0),"strong");
                            }
                            check(draws.get()==1&&sounds.equals(List.of("minecraft:block.sculk_sensor.clicking")),"dry activation sound");
                        }else{
                            receipt(world,calibrated,EMPTY,2,sense(calibrated,"active",power,false));age.addAndGet(duration-1);sim.tickAt(true,age.get(),0);
                            receipt(world,calibrated,EMPTY,2,sense(calibrated,"active",power,false));turn(sim,age);receipt(world,calibrated,EMPTY,2,sense(calibrated,"cooldown",0,false));
                            age.addAndGet(10);sim.tickAt(true,age.get(),0);receipt(world,calibrated,EMPTY,2,sense(calibrated,"inactive",0,false));
                            check(draws.get()==2&&sounds.getLast().equals("minecraft:block.sculk_sensor.clicking_stop")&&particles.size()==2,"scheduled stop");
                        }
                    }else if(wet){
                        turn(sim,age);receipt(world,calibrated,listener(step,travel-1,null,-1),3,initial);particle(particles,0,calibrated?-7.5:6.5,travel);particle(particles,1,calibrated?-7.5:6.5,travel);
                        for(int n=1;n<travel;n++)turn(sim,age);receipt(world,calibrated,EMPTY,1,sense(calibrated,"active",wetPower,true));check(draws.get()==0&&sounds.isEmpty(),"wet no draw");
                    }else if(mode.equals("busy")){
                        turn(sim,age);receipt(world,calibrated,EMPTY,3,initial);particle(particles,0,7.5,1);check(draws.get()==0&&sounds.isEmpty(),"busy ignores");
                    }else if(mode.equals("edge")){
                        turn(sim,age);receipt(world,calibrated,listener(event,0,null,-1),3,initial);
                        world.scheduleBlock(state("stone"),new BlockPos(0,4,0),99,0);
                        sim.checkpoint(age.get());turn(sim,age);
                        receipt(world,calibrated,listener(event,0,null,-1),3,initial);check(draws.get()==0&&particles.size()==1,"not delivered at non-ticking boundary");
                    }else{
                        turn(sim,age);receipt(world,calibrated,listener,3,initial);check(draws.get()==0&&particles.isEmpty(),"unsupported arrival or out-of-radius row untouched");
                    }
                }
                var packets=pubs.drain();
                check(dry&&pass>0?packets.size()==1&&HexFormat.of().formatHex(packets.getFirst().body()).equals(SOUND.get(pass-1)):packets.isEmpty(),"source-format sound bytes");
                var doc=disk.read(CENTER).orElseThrow();
                var expected=dry?(pass==0?row(calibrated,listener(event,2,null,-1),3):row(calibrated,EMPTY,2)):wet?row(calibrated,EMPTY,1):mode.equals("busy")?row(calibrated,EMPTY,3):mode.equals("edge")?row(calibrated,listener(event,0,null,-1),3):row(calibrated,listener,3);
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,mode.equals("calDuplicate")?List.of(expected,expected):List.of(expected))),"cold exact listener "+mode);
                var saved=TICKS.read(CENTER,doc.tag());
                var queued=(dry&&pass==1||wet)?List.of(new Saved(state(calibrated?CAL:SENSOR),POS,duration,0)):mode.equals("edge")?List.of(new Saved(state("stone"),new BlockPos(0,4,0),98,0)):List.of();
                check(saved.fluids().isEmpty()&&saved.blocks().equals(queued),"physical queue "+mode+" "+saved);
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static void noteReference(){
        System.out.println("R|"+LiveGameEvents.frequency("minecraft:note_block_play")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
        float[] distances={1f,2f,2.25f,4f,8f};
        for(long oldTick:new long[]{-1,0,8})for(long now:new long[]{0,1,8})for(int old: new int[]{1,10,15})
            for(int a=0;a<distances.length;a++)for(int b=0;b<distances.length;b++)
                System.out.println("T|"+oldTick+"|"+now+"|"+old+"|"+a+"|"+b+"|"+
                        (LiveSavedVibrations.takesCandidate(oldTick,now,distances[a],old,distances[b],10)?1:0));
    }
    private static CompoundTag noteEvent(BlockPos note,float distance){
        return new CompoundTag(Map.of("game_event",new StringTag("minecraft:note_block_play"),
                "distance",new FloatTag(distance),"pos",new ListTag(6,List.of(new DoubleTag(note.x()+.5),new DoubleTag(note.y()+.5),new DoubleTag(note.z()+.5)))));
    }
    private static void power(LivePlayWorld world,BlockPos note,boolean on)throws IOException{
        check(world.replace(note.offset(0,0,1),on?state("redstone_block"):0).isPresent(),"actual note power geometry");
    }
    private static void poweredNote()throws Exception {
        var dir=Files.createTempDirectory("note-vibration");var disk=new Columns(dir,sense("inactive",0,false),EMPTY,false,false,false);
        var age=new AtomicLong(0);var particles=new ArrayList<PlayParticlePackets.Update>();var draws=new AtomicInteger();
        BlockPos far=new BlockPos(4,6,8),near=new BlockPos(6,6,8),tie=new BlockPos(10,6,8),wool=new BlockPos(1,6,1);
        var expected=noteEvent(near,2);var distant=noteEvent(far,4);
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                var decoded=PlayParticlePackets.decode(packet);var ticks=((PlayParticlePackets.BlockVibration)decoded.particle().options()).arrivalTicks();
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(packet).equals(PARTICLE.get(ticks)),"actual native-format note vibration");
                particles.add(decoded);return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level draw");}
            public float nextFloat(){check(draws.getAndIncrement()==0,"one dry activation draw");return .25f;}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});
                    wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){
                            check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&vol==1f&&pitch==.85f,"actual sensor click");
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    blocks.notes.poweredVibrations(vibrations::notePowered);blocks.notes.feedback(pubs,DIM,seeds);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        for(var note:List.of(far,near,tie))check(world.replace(note,state("note_block")).isPresent(),"place stock note");
                        // Direct play is deliberately not admitted; a covered ordinary note is silent.
                        blocks.notes.play(far,world.state(far).orElseThrow());
                        receipt(world,false,EMPTY,3,sense("inactive",0,false));
                        check(world.replace(far.offset(0,1,0),state("stone")).isPresent(),"cover");
                        power(world,far,true);receipt(world,false,EMPTY,3,sense("inactive",0,false));power(world,far,false);
                        check(world.replace(far.offset(0,1,0),0).isPresent(),"uncover");
                        // Refusal before any candidate when the native region can contain an occluder.
                        check(world.replace(wool,state("white_wool")).isPresent(),"wool present");
                        power(world,far,true);receipt(world,false,EMPTY,3,sense("inactive",0,false));power(world,far,false);
                        check(world.replace(wool,0).isPresent(),"wool removed");
                        power(world,far,true);receipt(world,false,listener(null,0,distant,0),3,sense("inactive",0,false));
                        power(world,near,true);receipt(world,false,listener(null,0,expected,0),3,sense("inactive",0,false));
                        power(world,tie,true);receipt(world,false,listener(null,0,expected,0),3,sense("inactive",0,false));
                        sim.tickAt(true,age.get(),0);receipt(world,false,listener(null,0,expected,0),3,sense("inactive",0,false));
                        check(particles.isEmpty(),"same-tick selector not consumed");
                        power(world,far,false);age.incrementAndGet();power(world,far,true);
                        receipt(world,false,listener(null,0,expected,0),3,sense("inactive",0,false));
                        sim.tickAt(true,age.get(),0);receipt(world,false,listener(expected,1,null,-1),3,sense("inactive",0,false));
                        particle(particles,0,6.5,2);particle(particles,1,6.5,2);
                        power(world,far,false);power(world,far,true);
                        receipt(world,false,listener(expected,1,null,-1),3,sense("inactive",0,false));
                        check(draws.get()==0,"no RNG before arrival");
                    }else{
                        receipt(world,false,listener(expected,1,null,-1),3,sense("inactive",0,false));
                        turn(sim,age);receipt(world,false,EMPTY,10,sense("active",12,false));
                        particle(particles,2,7.5,1);check(particles.size()==3&&draws.get()==1,"one native arrival");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(pass==0?row(false,listener(expected,1,null,-1),3):row(false,EMPTY,10)))),"physical note selector/arrival");
                check(TICKS.read(CENTER,doc.tag()).blocks().equals(pass==0?List.of():List.of(new Saved(state(SENSOR),POS,30,0))),"physical note vibration timer");
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static void gateReference(){
        for(String name:new String[]{"block_open","block_close"})
            System.out.println("R|"+name+"|"+LiveGameEvents.frequency("minecraft:"+name)+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
        float[] distances={1f,2f,2.25f,4f,8f};
        for(long oldTick:new long[]{-1,0,8})for(long now:new long[]{0,1,8})
            for(int old:new int[]{10,9})for(int next:new int[]{10,9})for(int a=0;a<distances.length;a++)for(int b=0;b<distances.length;b++)
                System.out.println("T|"+oldTick+"|"+now+"|"+old+"|"+next+"|"+a+"|"+b+"|"+
                        (LiveSavedVibrations.takesCandidate(oldTick,now,distances[a],old,distances[b],next)?1:0));
    }
    private static CompoundTag gateEvent(BlockPos gate,boolean open){
        return new CompoundTag(Map.of("game_event",new StringTag(open?"minecraft:block_open":"minecraft:block_close"),
                "distance",new FloatTag(2),"pos",new ListTag(6,List.of(new DoubleTag(gate.x()+.5),new DoubleTag(gate.y()+.5),new DoubleTag(gate.z()+.5)))));
    }
    private static void poweredGate()throws Exception {
        var dir=Files.createTempDirectory("gate-vibration");var disk=new Columns(dir,sense("inactive",0,false),EMPTY,false,false,false);
        var age=new AtomicLong(0);var particles=new ArrayList<PlayParticlePackets.Update>();var draws=new AtomicInteger();
        var sounds=new ArrayList<String>();var gates=new AtomicInteger();
        BlockPos gate=new BlockPos(6,6,8),wool=new BlockPos(1,6,1);
        var opened=gateEvent(gate,true);var closed=gateEvent(gate,false);
        var pubs=new LiveBlockPublications();
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                var decoded=PlayParticlePackets.decode(packet);var ticks=((PlayParticlePackets.BlockVibration)decoded.particle().options()).arrivalTicks();
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(packet).equals(PARTICLE.get(ticks)),"source-format gate vibration");
                particles.add(decoded);return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level draw");}
            public float nextFloat(){draws.incrementAndGet();return .25f;}
        };
        try{
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});
                wref[0]=world;world.bind(sim);
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float vol,float pitch){
                        check(vol==1f,"stock sound volume");sounds.add(id);
                        if(p.equals(gate)){
                            int count=gates.getAndIncrement();boolean open=(count&1)==0;
                            check(id.equals("minecraft:block.fence_gate."+(open?"open":"close"))&&
                                  Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.1f+.9f),"gate native sound/draw");
                            // Native power/open state first, sound second, source-less candidate third.
                            int gateState=world.state(gate).orElseThrow();
                            check(bref[0].prop(gateState,"open").equals(Boolean.toString(open))&&bref[0].prop(gateState,"powered").equals(Boolean.toString(open)),"state precedes sound");
                            var before=count==2?listener(null,0,closed,0):count==3?listener(null,0,opened,0):EMPTY;
                            check(world.blockEntity(POS).orElseThrow().children().get("listener").equals(before),"sound precedes event");
                        }else{
                            check(p.equals(POS)&&id.startsWith("minecraft:block.sculk_sensor.clicking")&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"sensor draw");
                        }
                    }
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },random,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));blocks.fenceGateVibrations(vibrations::fenceGatePowered);
                sref[0]=new LiveStockStations(world,level,blocks,null);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                check(world.replace(gate,state("oak_fence_gate")).isPresent(),"place stock gate");
                // Change powered while the open bit already agrees: no swing,
                // no sound, no vibration. Then restore the complementary state.
                check(world.replace(gate,state("oak_fence_gate","open","true","powered","false"),2).isPresent(),"already open");
                power(world,gate,true);receipt(world,false,EMPTY,3,sense("inactive",0,false));
                check(world.replace(gate,state("oak_fence_gate","open","false","powered","true"),2).isPresent(),"already closed");
                power(world,gate,false);receipt(world,false,EMPTY,3,sense("inactive",0,false));
                check(draws.get()==0&&sounds.isEmpty(),"no actual swing");
                check(world.replace(wool,state("white_wool")).isPresent(),"exclude initial powered source");
                power(world,gate,true);receipt(world,false,EMPTY,3,sense("inactive",0,false));
                check(world.replace(wool,0).isPresent(),"clear source region");
                power(world,gate,false);receipt(world,false,listener(null,0,closed,0),3,sense("inactive",0,false));
                power(world,gate,true);receipt(world,false,listener(null,0,opened,0),3,sense("inactive",0,false));
                power(world,gate,false);receipt(world,false,listener(null,0,opened,0),3,sense("inactive",0,false));
                turn(sim,age);receipt(world,false,listener(opened,1,null,-1),3,sense("inactive",0,false));
                particle(particles,0,6.5,2);particle(particles,1,6.5,2);
                turn(sim,age);receipt(world,false,EMPTY,10,sense("active",12,false));
                // Inactive-only admission: raise the gate while active; no selector mutation.
                power(world,gate,true);receipt(world,false,EMPTY,10,sense("active",12,false));
                age.addAndGet(30);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,sense("cooldown",0,false));
                age.addAndGet(10);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,sense("inactive",0,false));
                power(world,gate,false);receipt(world,false,listener(null,0,closed,42),10,sense("inactive",0,false));
                turn(sim,age);receipt(world,false,listener(closed,1,null,-1),10,sense("inactive",0,false));
                particle(particles,2,6.5,2);
                turn(sim,age);receipt(world,false,EMPTY,9,sense("active",12,false));
                check(particles.size()==3&&gates.get()==6&&sounds.size()==9&&draws.get()==9,"six gate draws and two activation/one stop, exact reload lifetime");
            }
            var doc=disk.read(CENTER).orElseThrow();
            check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,EMPTY,9)))),"physical gate-vibration receipt");
            check(TICKS.read(CENTER,doc.tag()).blocks().equals(List.of(new Saved(state(SENSOR),POS,30,0))),"physical gate sensor timer");
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static void buttonReference(){
        System.out.println("R|block_deactivate|"+LiveGameEvents.frequency("minecraft:block_deactivate")+"|"+LiveSavedVibrations.NOTE_POST_RADIUS+"|"+LiveSavedVibrations.NOTE_LISTENER_RADIUS);
        for(int i=0;i<R.blockTypeCount();i++){
            String name=R.blockName(i);
            if(name.endsWith("_button"))System.out.println("B|"+name+"|"+(LiveSavedVibrations.sourceLessStoneButton(name)?1:0));
        }
    }
    private static void releasedStoneButton(String button)throws Exception {
        BlockPos source=new BlockPos(6,6,8),wood=new BlockPos(8,6,6),stale=new BlockPos(5,6,4),lamp=new BlockPos(6,5,9);
        int released=state(button,"face","floor","facing","north","powered","false");
        int pressed=state(button,"face","floor","facing","north","powered","true");
        int woodReleased=state("oak_button","face","floor","facing","north","powered","false");
        int woodPressed=state("oak_button","face","floor","facing","north","powered","true");
        var initial=Map.of(source,pressed,wood,woodPressed,stale,released,
            source.offset(0,-1,0),state("stone"),wood.offset(0,-1,0),state("stone"),stale.offset(0,-1,0),state("stone"),
            lamp,state("redstone_lamp","lit","true"));
        var first=List.of(new Saved(state("oak_button"),wood,1,0),new Saved(state(button),source,1,0),new Saved(state(button),stale,1,0));
        var dir=Files.createTempDirectory("button-vibration");
        var disk=new Columns(dir,sense("inactive",0,false),EMPTY,false,false,false,initial,first);
        var age=new AtomicLong(0);var particles=new ArrayList<PlayParticlePackets.Update>();var draws=new AtomicInteger();var sounds=new ArrayList<String>();
        var expected=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_deactivate"),"distance",new FloatTag(2),
                "pos",new ListTag(6,List.of(new DoubleTag(6.5),new DoubleTag(6.5),new DoubleTag(8.5)))));
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        List<String> soundBytes=List.of(
            "789a0a040000004400000034000000343f8000003f800000e220a8397b1dcdaf",
            "78cd08040000003400000034000000443f8000003f8000006e789e6aa1b965f4",
            "78e007040000004400000034000000443f8000003f59999a06c45d188009454f");
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                var decoded=PlayParticlePackets.decode(packet);var ticks=((PlayParticlePackets.BlockVibration)decoded.particle().options()).arrivalTicks();
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(packet).equals(PARTICLE.get(ticks)),"source-format button vibration");
                particles.add(decoded);return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level draw");}
            public float nextFloat(){check(draws.getAndIncrement()==0,"one dry sensor draw");return .25f;}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()!=null){
                            var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                            if(p.x()==source.x()&&p.y()==source.y()&&p.z()==source.z())check(wref[0].updateFlags()==3,"native button flags3");
                            bref[0].changed(e,wref[0].updateFlags());
                        }
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){
                            sounds.add(id);check(vol==1f,"native stock volume");
                            pubs.stockBlockSound(DIM,p,id,vol,pitch,seeds.getAsLong());
                            if(p.equals(source)||p.equals(wood)){
                                check(id.equals(p.equals(source)?"minecraft:block.stone_button.click_off":"minecraft:block.wooden_button.click_off")&&pitch==1f,"button click no draw");
                                check(world.state(p).orElseThrow()==(p.equals(source)?released:woodReleased),"release state before sound");
                                check(world.blockEntity(POS).orElseThrow().children().get("listener").equals(EMPTY),"sound before candidate");
                            }else check(p.equals(POS)&&id.equals("minecraft:block.sculk_sensor.clicking")&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"sensor dry sound");
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                    vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));
                    blocks.stoneButtonVibrations(vibrations::stoneButtonReleased);
                    sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        receipt(world,false,EMPTY,3,sense("inactive",0,false));
                        check(world.state(source).orElseThrow()==pressed&&world.state(wood).orElseThrow()==woodPressed,"actual saved pressed states");
                        turn(sim,age);receipt(world,false,listener(null,0,expected,1),3,sense("inactive",0,false));
                        check(world.state(source).orElseThrow()==released&&world.state(wood).orElseThrow()==woodReleased&&world.state(stale).orElseThrow()==released,"actual release only");
                        check(sounds.equals(List.of("minecraft:block.wooden_button.click_off","minecraft:block.stone_button.click_off"))&&draws.get()==0&&particles.isEmpty(),"scheduled releases, no same-turn travel / wood candidate / stale sound");
                    }else{
                        receipt(world,false,listener(null,0,expected,1),3,sense("inactive",0,false));
                        turn(sim,age);receipt(world,false,listener(expected,1,null,-1),3,sense("inactive",0,false));
                        particle(particles,0,6.5,2);particle(particles,1,6.5,2);
                        turn(sim,age);receipt(world,false,EMPTY,9,sense("active",12,false));
                        check(sounds.size()==3&&draws.get()==1&&particles.size()==2,"one arrival");
                    }
                }
                var packetBytes=pubs.drain().stream().map(packet->HexFormat.of().formatHex(packet.body())).toList();
                check(packetBytes.equals(pass==0?soundBytes.subList(0,2):soundBytes.subList(2,3)),"source-format release and arrival sound bodies");
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(pass==0?row(false,listener(null,0,expected,1),3):row(false,EMPTY,9)))),"physical button selected/arrived");
                var queue=TICKS.read(CENTER,doc.tag()).blocks();
                var lampTick=new Saved(state("redstone_lamp"),lamp,pass==0?4:2,0);
                check(queue.equals(pass==0?List.of(lampTick):List.of(lampTick,new Saved(state(SENSOR),POS,30,0))),"attached support lamp and sensor saved ticks "+queue);
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static int trapState(boolean open,boolean wet){
        return state("oak_trapdoor","facing","north","half","bottom","open",Boolean.toString(open),
            "powered",Boolean.toString(open),"waterlogged",Boolean.toString(wet));
    }
    private static int savedBlock(ChunkNbtDocument doc,BlockPos at)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(at.x()&15,at.y(),at.z()&15);
    }
    private static void poweredTrapdoor(boolean wet)throws Exception {
        BlockPos trap=new BlockPos(6,6,8);int inactive=sense("inactive",0,false);
        var opened=gateEvent(trap,true);var closed=gateEvent(trap,false);
        var age=new AtomicLong(0);
        var dir=Files.createTempDirectory("trapdoor-vibration");
        var refused=new AtomicBoolean(true);var combined=new AtomicInteger();
        var disk=new Columns(dir,inactive,EMPTY,false,false,false,Map.of(trap,trapState(false,wet),trap.offset(0,-1,0),state("stone")),List.of()){
            @Override public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean allowed)throws IOException{
                if(p.equals(CENTER)){
                    int a=savedBlock(before,trap),b=savedBlock(after,trap);
                    if(a!=b){
                        boolean open=b==trapState(true,wet);
                        check(after.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,listener(null,0,open?opened:closed,age.get()),open?3:10)))),"same-column trapdoor plus checked candidate");
                        if(refused.getAndSet(false))throw new IOException("expected trapdoor plus vibration storage refusal");
                        combined.incrementAndGet();
                    }
                }
                super.save(p,before,after,allowed);
            }
        };
        var particles=new ArrayList<PlayParticlePackets.Update>();var sounds=new ArrayList<String>();var ordering=new ArrayList<String>();var draws=new AtomicInteger();
        var pubs=new LiveBlockPublications();
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                var decoded=PlayParticlePackets.decode(packet);var ticks=((PlayParticlePackets.BlockVibration)decoded.particle().options()).arrivalTicks();
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(packet).equals(PARTICLE.get(ticks)),"source-format trapdoor vibration");
                particles.add(decoded);return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level draw");}
            public float nextFloat(){draws.incrementAndGet();return .25f;}
        };
        try{
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no water turn in fixture");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{
                    if(e.block()==null)return;
                    var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                    if(p.x()==trap.x()&&p.y()==trap.y()&&p.z()==trap.z()){
                        check(wref[0].updateFlags()==2&&!ordering.isEmpty()&&ordering.getLast().equals("sound"),"sound before trapdoor state publication");
                        ordering.add("edit");
                    }
                    bref[0].changed(e,wref[0].updateFlags());
                });wref[0]=world;world.bind(sim);
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float vol,float pitch){
                        sounds.add(id);check(vol==1f,"native stock volume");
                        if(p.equals(trap)){
                            ordering.add("sound");
                            check(Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.1f+.9f),"native trapdoor pitch");
                            try{
                                boolean open=ordering.size()==1;
                                var doc=disk.read(CENTER).orElseThrow();
                                check(savedBlock(doc,trap)==trapState(open,wet)&&
                                     doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,listener(null,0,open?opened:closed,age.get()),open?3:10)))),"both persisted before feedback");
                                check(particles.size()==(open?0:2),"no receiver processing during pre-publication sound");
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }else check(p.equals(POS)&&id.startsWith("minecraft:block.sculk_sensor.clicking")&&
                            Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native sensor pitch");
                    }
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },random,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));blocks.trapdoorVibrations(vibrations::poweredTrapdoorCandidate);
                sref[0]=new LiveStockStations(world,level,blocks,null);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                try{
                    power(world,trap,true);throw new AssertionError("expected combined write refusal");
                }catch(java.io.UncheckedIOException failure){
                    check(failure.getCause().getMessage().contains("expected trapdoor plus vibration storage refusal"),"actual storage refusal");
                }
                var failed=disk.read(CENTER).orElseThrow();
                check(savedBlock(failed,trap)==trapState(false,wet)&&
                      failed.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,EMPTY,3))))&&
                      combined.get()==0&&draws.get()==0&&sounds.isEmpty()&&ordering.isEmpty()&&particles.isEmpty(),"failed write publishes neither candidate nor source");
                world.flush();world.flush();
                receipt(world,false,listener(null,0,opened,0),3,inactive);
                check(world.state(trap).orElseThrow()==trapState(true,wet)&&combined.get()==1&&draws.get()==1&&ordering.equals(List.of("sound","edit")),"retry publishes both and feedback once");
                turn(sim,age);receipt(world,false,listener(opened,1,null,-1),3,inactive);
                particle(particles,0,6.5,2);particle(particles,1,6.5,2);
                turn(sim,age);receipt(world,false,EMPTY,10,sense("active",12,false));
                if(!wet){
                    age.addAndGet(30);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,sense("cooldown",0,false));
                    age.addAndGet(10);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,inactive);
                    power(world,trap,false);receipt(world,false,listener(null,0,closed,42),10,inactive);
                    turn(sim,age);receipt(world,false,listener(closed,1,null,-1),10,inactive);particle(particles,2,6.5,2);
                    turn(sim,age);receipt(world,false,EMPTY,9,sense("active",12,false));
                    check(particles.size()==3&&combined.get()==2&&draws.get()==5&&ordering.equals(List.of("sound","edit","sound","edit")),"two durable actual trapdoor source receipts");
                }else check(particles.size()==2&&combined.get()==1&&draws.get()==2,"wet source and sensor receipt");
            }
            var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
            check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,EMPTY,wet?10:9)))),"physical source/arrival");
            check(saved.blocks().equals(List.of(new Saved(state(SENSOR),POS,30,0)))&&
                  saved.fluids().equals(wet?List.of(new Saved(1,trap,3,0)):List.of()),"physical receiver queue and wet source after-publication schedule "+saved);
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static int doorState(boolean open,boolean upper){
        return state("oak_door","facing","north","half",upper?"upper":"lower","hinge","left",
                "open",Boolean.toString(open),"powered",Boolean.toString(open));
    }
    private static CompoundTag doorEvent(BlockPos origin,boolean opened){
        double dx=origin.x()-POS.x(),dy=origin.y()-POS.y(),dz=origin.z()-POS.z();
        return new CompoundTag(Map.of("game_event",new StringTag(opened?"minecraft:block_open":"minecraft:block_close"),
                "distance",new FloatTag((float)Math.sqrt(dx*dx+dy*dy+dz*dz)),
                "pos",new ListTag(6,List.of(new DoubleTag(origin.x()+.5),new DoubleTag(origin.y()+.5),new DoubleTag(origin.z()+.5)))));
    }
    private static void poweredDoor(boolean upperSource)throws Exception {
        BlockPos lower=new BlockPos(6,6,8),upper=lower.offset(0,1,0),trigger=upperSource?upper:lower;
        int inactive=sense("inactive",0,false),strength=upperSource?11:12;
        var opened=doorEvent(trigger,true);var closed=doorEvent(trigger,false);
        var age=new AtomicLong(0);var dir=Files.createTempDirectory("door-vibration");
        var refused=new AtomicBoolean(true);var combined=new AtomicInteger();
        var disk=new Columns(dir,inactive,EMPTY,false,false,false,
                Map.of(lower,doorState(false,false),upper,doorState(false,true),lower.offset(0,-1,0),state("stone")),List.of()){
            @Override public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean allowed)throws IOException{
                if(p.equals(CENTER)){
                    int a=savedBlock(before,lower),b=savedBlock(after,lower),c=savedBlock(before,upper),d=savedBlock(after,upper);
                    if(a!=b||c!=d){
                        boolean open=b==doorState(true,false);
                        check(a==doorState(!open,false)&&c==doorState(!open,true)&&b==doorState(open,false)&&d==doorState(open,true),"same physical intact pair");
                        check(after.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,listener(null,0,open?opened:closed,age.get()),open?3:10)))),"same-column pair plus actual triggered-half candidate");
                        if(refused.getAndSet(false))throw new IOException("expected pair plus vibration storage refusal");
                        combined.incrementAndGet();
                    }
                }
                super.save(p,before,after,allowed);
            }
        };
        var particles=new ArrayList<PlayParticlePackets.Update>();var sounds=new ArrayList<String>();var ordering=new ArrayList<String>();var draws=new AtomicInteger();
        var pubs=new LiveBlockPublications();
        pubs.bindVibrationParticles((dimension,at,packet)->{
            try{
                var decoded=PlayParticlePackets.decode(packet);
                var options=(PlayParticlePackets.BlockVibration)decoded.particle().options();
                String expected=upperSource?
                    "313b000000020000008006020000401a000000000000401e00000000000040210000000000000000000000000000000000000000000000000000000000000100":PARTICLE.get(options.arrivalTicks());
                check(dimension.equals(DIM)&&HexFormat.of().formatHex(packet).equals(expected)&&options.arrivalTicks()==2,"native-format actual door half particle bytes");
                particles.add(decoded);return true;
            }catch(IOException e){throw new AssertionError(e);}
        });
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level draw");}
            public float nextFloat(){draws.incrementAndGet();return .25f;}
        };
        try{
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var sref=new LiveStockStations[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid");}
                    public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,null,vref[0]);}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    public void released(BlockPos.ChunkPos p){vref[0].unload(p);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{
                    if(e.block()==null)return;var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                    if(p.x()==lower.x()&&p.z()==lower.z()&&(p.y()==lower.y()||p.y()==upper.y())){
                        check(wref[0].updateFlags()==2,"exact source door flags2");ordering.add(p.y()==trigger.y()?"trigger":"other");
                    }
                    bref[0].changed(e,wref[0].updateFlags());
                });wref[0]=world;world.bind(sim);
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float vol,float pitch){
                        sounds.add(id);check(vol==1f,"native stock volume");
                        if(p.equals(trigger)){
                            ordering.add("sound");boolean open=ordering.size()==1;
                            check(id.equals("minecraft:block.wooden_door."+(open?"open":"close"))&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.1f+.9f),"native triggered-half sound");
                            try{
                                var saved=disk.read(CENTER).orElseThrow();
                                check(savedBlock(saved,lower)==doorState(open,false)&&savedBlock(saved,upper)==doorState(open,true)&&
                                    saved.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,listener(null,0,open?opened:closed,age.get()),open?3:10)))),"both halves and private candidate durable before feedback");
                                check(particles.size()==(open?0:2),"no receiver processing during sound");
                            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                        }else check(p.equals(POS)&&id.startsWith("minecraft:block.sculk_sensor.clicking")&&
                                Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits(.25f*.2f+.8f),"native dry sensor pitch");
                    }
                },random,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,world,blocks);vref[0]=vibrations;
                vibrations.feedback((at,target,ticks)->pubs.vibration(DIM,at,target,ticks));blocks.doorVibrations(vibrations::poweredDoorCandidate);
                sref[0]=new LiveStockStations(world,level,blocks,null);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                try{
                    check(world.replace(trigger.offset(1,0,0),state("redstone_block")).isPresent(),"real triggered half power");
                    throw new AssertionError("expected pair write refusal");
                }catch(java.io.UncheckedIOException failure){
                    check(failure.getCause().getMessage().contains("expected pair plus vibration storage refusal"),"actual pair storage refusal");
                }
                var failed=disk.read(CENTER).orElseThrow();
                check(savedBlock(failed,lower)==doorState(false,false)&&savedBlock(failed,upper)==doorState(false,true)&&
                      failed.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,EMPTY,3))))&&
                      combined.get()==0&&draws.get()==0&&sounds.isEmpty()&&ordering.isEmpty()&&particles.isEmpty(),"failed pair leaves both halves and selector unchanged");
                world.flush();world.flush();
                receipt(world,false,listener(null,0,opened,0),3,inactive);
                check(combined.get()==1&&draws.get()==1&&ordering.equals(List.of("sound","trigger","other")),"retry pair+selector and source feedback exactly once");
                turn(sim,age);receipt(world,false,listener(opened,1,null,-1),3,inactive);
                check(particles.size()==2&&particles.stream().allMatch(p->p.x()==6.5&&p.y()==trigger.y()+.5&&p.z()==8.5),"actual triggered half center");
                turn(sim,age);receipt(world,false,EMPTY,10,sense("active",strength,false));
                if(!upperSource){
                    age.addAndGet(30);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,sense("cooldown",0,false));
                    age.addAndGet(10);sim.tickAt(true,age.get(),0);receipt(world,false,EMPTY,10,inactive);
                    check(world.replace(trigger.offset(1,0,0),0).isPresent(),"real lower half closing edge");
                    receipt(world,false,listener(null,0,closed,42),10,inactive);
                    turn(sim,age);receipt(world,false,listener(closed,1,null,-1),10,inactive);particle(particles,2,6.5,2);
                    turn(sim,age);receipt(world,false,EMPTY,9,sense("active",12,false));
                    check(particles.size()==3&&combined.get()==2&&draws.get()==5&&ordering.equals(List.of("sound","trigger","other","sound","trigger","other")),"two actual atomic door source receipts");
                }else check(particles.size()==2&&combined.get()==1&&draws.get()==2,"upper half source receipt");
            }
            var saved=disk.read(CENTER).orElseThrow();
            check(saved.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(false,EMPTY,upperSource?10:9)))), "physical pair arrival");
            check(TICKS.read(CENTER,saved.tag()).blocks().equals(List.of(new Saved(state(SENSOR),POS,30,0))),"actual pair sensor queue");
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static void turn(TicketedStockSimulation sim,AtomicLong age)throws IOException{age.incrementAndGet();sim.tickAt(true,age.get(),0);}
    private static void particle(List<PlayParticlePackets.Update> particles,int i,double x,int delay){
        var p=particles.get(i);check(p.x()==x&&p.y()==6.5&&p.z()==8.5&&((PlayParticlePackets.BlockVibration)p.particle().options()).arrivalTicks()==delay,"particle interpolation "+p);
    }
    private static class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        private final int initial;private final CompoundTag listener;private final boolean resonator,calibrated,duplicate;
        private final Map<BlockPos,Integer> extra;private final List<Saved> first;
        Columns(Path dir,int initial,CompoundTag listener,boolean resonator,boolean calibrated,boolean duplicate){this(dir,initial,listener,resonator,calibrated,duplicate,Map.of(),List.of());}
        Columns(Path dir,int initial,CompoundTag listener,boolean resonator,boolean calibrated,boolean duplicate,Map<BlockPos,Integer> extra,List<Saved> first){this.dir=dir;this.initial=initial;this.listener=listener;this.resonator=resonator;this.calibrated=calibrated;this.duplicate=duplicate;this.extra=extra;this.first=first;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0){palette.set(POS.x(),POS.y(),POS.z(),initial);extra.forEach((at,value)->palette.set(at.x(),at.y(),at.z(),value));if(resonator)palette.set(POS.x()+1,POS.y(),POS.z(),state("amethyst_block"));}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){f.put("block_entities",new ListTag(10,duplicate?List.of(row(calibrated,listener,3),row(calibrated,listener,3)):List.of(row(calibrated,listener,3))));f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(first,List.of())).children());}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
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
