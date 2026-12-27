package calcite.runtime;

import calcite.game.*;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual stock ticketed resident owner, committed physical scoreboard and Anvil rows. */
public final class ResidentTeamAlertTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final UUID HURT=new UUID(1785,1),ALLY=new UUID(1785,2),NEUTRAL=new UUID(1785,3),
            HURTER=new UUID(1785,4),FELLOW=new UUID(1785,5),PLAYER=new UUID(1785,6),SECOND=new UUID(1785,7);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag mob(UUID who,String type,double x,double z,boolean noAI){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(type));f.put("UUID",LiveItemEntities.uuidTag(who));
        f.put("Pos",vec(x,64,z));f.put("Motion",vec(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)(noAI?1:0)));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Health",new FloatTag(20));f.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static CompoundTag team(String name,String... members){
        return new CompoundTag(Map.of("Name",new StringTag(name),"Players",
                new ListTag(8,Arrays.stream(members).map(x->(Tag)new StringTag(x)).toList())));
    }
    private static void teams(SavedWorldStart.StockScoreboardSave save,CompoundTag... rows)throws Exception{
        var before=save.data();var f=new LinkedHashMap<>(before.children());
        f.put("Teams",new ListTag(10,List.of(rows)));
        save.checkpoint(before,new CompoundTag(f));
    }
    private static void seedTerrain(Path root)throws Exception{
        Path dir=root.resolve("dimensions/minecraft/overworld/region");
        for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++){
            var pos=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(pos,-4);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
        }
    }
    private static TicketedStockWorld.MultiDimension world(Path root,SavedWorldStart save)throws Exception{
        var tag=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
        var settings=(CompoundTag)tag.children().get("data");
        var spec=new TicketedStockWorld.Spec(DIM,settings,SavedChunkTicks.stockOwner(),
                pos->{throw new AssertionError("fixture must not generate "+pos);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError("not a block tick");}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("not a fluid tick");}
                    public void save(calcite.game.BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long age){}
                },2,2,true,1,1,()->false,t->{throw new AssertionError("not a function tick");});
        return new TicketedStockWorld.MultiDimension(save,List.of(spec));
    }
    private static void prepare(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(WEST,new Ticket(Type.FORCED,31)),
                new TicketSavedData.Restored(EAST,new Ticket(Type.FORCED,31))));
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!level.entityTickingColumns().containsAll(List.of(WEST,EAST))){
            if(System.nanoTime()>stop)throw new AssertionError("actual owner preparation timeout");
            for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++){
                var pos=new ChunkPos(x,z);if(level.full(pos).isEmpty())level.startWork(pos,true);
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();Thread.sleep(1);
        }
    }
    private static int id(LiveItemEntities owner,UUID who){return owner.mobViews().stream().filter(v->v.uuid().equals(who)).findFirst().orElseThrow().entity();}
    private static void hit(LiveItemEntities owner,UUID victim,UUID attacker)throws Exception{
        owner.smallFireballHit(id(owner,victim),new Vec3(0,0,.1),attacker);
    }
    private static void tick(LiveItemEntities owner,int first,int count)throws Exception{
        for(int i=first;i<first+count;i++)owner.tick(List.of(WEST,EAST),i,2);
    }
    private static void player(LiveItemEntities owner,Vec3 pos,String name){
        var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(pos,ZERO,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,pos,pos,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,900,motion,-1,-1,ResidentHostileSight.PLAIN,null,name);
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void deadHurter(Path root)throws Exception{
        Files.createDirectory(root);SavedWorldStartTest.setUp(root);seedTerrain(root);
        var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        var weak=new LinkedHashMap<>(mob(HURTER,"minecraft:blaze",9.4,8.5,true).children());
        weak.put("Health",new FloatTag(1));
        disk.initializeIfAbsent(WEST,List.of(mob(HURT,"minecraft:zombie",8.5,8.5,false),
                new CompoundTag(weak),mob(ALLY,"minecraft:zombie",5.5,8.5,true)),0,()->{});
        try(var save=SavedWorldStart.open(root);var world=world(root,save)){
            world.bindItems(save,new AtomicInteger()::incrementAndGet);prepare(world.level(DIM));
            var o=world.liveItems(DIM).orElseThrow();o.activate(WEST);o.activate(EAST);
            tick(o,1,2);hit(o,HURT,HURTER);tick(o,3,3);
            var body=o.mobViews().stream().filter(v->v.uuid().equals(HURTER)).findFirst().orElseThrow();
            eq(body.health(),0F);eq(o.mobGoalTarget(ALLY),null);
            world.checkpointEntities();
            eq(disk.read(WEST).entities().stream().filter(row->HURTER.equals(LiveItemEntities.uuid(row.children().get("UUID"))))
                    .findFirst().orElseThrow().children().get("Health"),new FloatTag(0));
        }
    }
    public static void main(String[] args)throws Exception{
        boolean baseline=Arrays.equals(args,new String[]{"--old-owner-probe"});
        Path scratch=Files.createTempDirectory("resident-team-alert");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            SavedWorldStartTest.setUp(root);seedTerrain(root);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            disk.initializeIfAbsent(WEST,List.of(mob(HURT,"minecraft:zombie",8.5,8.5,false),
                    mob(HURTER,"minecraft:blaze",9.5,8.5,true),mob(ALLY,"minecraft:zombie",3.5,8.5,true),
                    mob(NEUTRAL,"minecraft:zombie",4.5,8.5,true),
                    mob(FELLOW,"minecraft:zombie",5.5,8.5,false)),0,()->{});
            disk.initializeIfAbsent(EAST,List.of(mob(SECOND,"minecraft:blaze",22.5,8.5,true)),0,()->{});
            try(var save=SavedWorldStart.open(root)){
                var board=save.stockScoreboard();
                teams(board,team("red",HURTER.toString(),ALLY.toString(),FELLOW.toString()),team("blue",NEUTRAL.toString()));
                try(var world=world(root,save)){
                    world.bindItems(save,new AtomicInteger()::incrementAndGet);
                    prepare(world.level(DIM));var o=world.liveItems(DIM).orElseThrow();o.activate(WEST);o.activate(EAST);
                    tick(o,1,2);
                    // Same-team attacker is not taken up. No target may be created by a damage source merely because it is alive.
                    hit(o,FELLOW,HURTER);tick(o,3,3);
                    eq(o.mobGoalTarget(FELLOW),null);
                    if(args.length>0&&baseline)return;
                    // A committed team change during actual melee settlement
                    // must already be seen by the immediately following alert.
                    teams(board,team("red",HURTER.toString(),FELLOW.toString()),team("blue",NEUTRAL.toString()));
                    var edited=new java.util.concurrent.atomic.AtomicBoolean();
                    var unbind=o.onResidentDamage(event->{
                        if(HURT.equals(event.attacker())&&HURTER.equals(event.victim())&&event.damageType().equals("minecraft:mob_attack")
                                &&edited.compareAndSet(false,true)){
                            try{teams(board,team("red",HURTER.toString(),ALLY.toString(),FELLOW.toString()),team("blue",NEUTRAL.toString()));}
                            catch(Exception failure){throw new IllegalStateException(failure);}
                        }
                        return new LiveItemEntities.DamageDecision(false,event.amount(),event.knockback());
                    });
                    hit(o,HURT,HURTER);tick(o,6,3);
                    unbind.run();check(edited.get(),"same-turn actual melee did not commit team change");
                    eq(o.mobGoalTarget(HURT),HURTER);eq(o.mobGoalTarget(ALLY),null);
                    eq(o.mobGoalTarget(FELLOW),null);eq(o.mobGoalTarget(NEUTRAL),HURTER);
                    // A committed team change becomes visible without resetting entities or reading another file.
                    teams(board,team("red",HURT.toString(),HURTER.toString(),ALLY.toString(),FELLOW.toString()),team("blue",NEUTRAL.toString()));
                    tick(o,9,4);eq(o.mobGoalTarget(HURT),null);
                    // A new player target is keyed by verified profile name, not UUID.
                    teams(board,team("red",HURT.toString(),FELLOW.toString(),HURTER.toString(),"Alice",PLAYER.toString(),ALLY.toString()),team("blue",NEUTRAL.toString()));
                    var commands=StockScoreboardCommands.open(save);
                    var broadcasts=new ArrayList<byte[]>();
                    PreparedCohortService.CommandAccess access=new PreparedCohortService.CommandAccess(){
                        public boolean give(List<UUID> who,calcite.wire.ScalarItemStacks.Stack item,int count){return false;}
                        public void broadcast(List<byte[]> packets){broadcasts.addAll(packets);}
                    };
                    for(int i=13;i<55;i++){player(o,new Vec3(8.5,64,12.5),"Alice");tick(o,i,1);}
                    eq(o.mobGoalTarget(HURT),null);eq(o.mobGoalTarget(FELLOW),null);
                    // A player's UUID alone is not its scoreboard holder.
                    check(commands.execute("team leave Alice",2,true,null,List.of(),access).isPresent(),"existing team leave");
                    for(int i=55;i<105;i++){player(o,new Vec3(8.5,64,12.5),"Alice");tick(o,i,1);}
                    eq(o.mobGoalTarget(HURT),PLAYER);
                    // Now join the correct key again. The old target is dropped at its continuation gate.
                    check(commands.execute("team join red Alice",2,true,null,List.of(),access).isPresent(),"existing team join");
                    eq(broadcasts.size(),2);
                    for(int i=105;i<115;i++){player(o,new Vec3(8.5,64,12.5),"Alice");tick(o,i,1);}
                    eq(o.mobGoalTarget(HURT),null);
                    // No proven team membership if a saved duplicate makes this cut ambiguous.
                    teams(board,team("red",HURT.toString(),HURTER.toString()),team("other",HURT.toString()));
                    for(int i=115;i<150;i++){player(o,new Vec3(8.5,64,12.5),"Alice");tick(o,i,1);}
                    eq(o.mobGoalTarget(HURT),null);
                    teams(board,team("red",HURT.toString(),FELLOW.toString(),HURTER.toString(),"Alice",ALLY.toString()),team("blue",NEUTRAL.toString()));
                    world.checkpointEntities();
                }
            }
            // Physical reopen uses the same persisted team membership rather than retaining a JVM object.
            try(var save=SavedWorldStart.open(root);var world=world(root,save)){
                world.bindItems(save,new AtomicInteger()::incrementAndGet);prepare(world.level(DIM));
                var o=world.liveItems(DIM).orElseThrow();o.activate(WEST);o.activate(EAST);
                for(int i=1;i<45;i++){player(o,new Vec3(8.5,64,12.5),"Alice");tick(o,i,1);}
                eq(o.mobGoalTarget(HURT),null);
                eq(o.mobGoalTarget(FELLOW),null);
            }
            deadHurter(scratch.resolve("dead"));
        }finally{clean(scratch);}
        System.out.println("ResidentTeamAlertTest: actual owner/Anvil committed team IDs, resident/player target filtering, same-turn melee edit then alert, dead hurter, malformed refusal, cold reopen");
    }
}
