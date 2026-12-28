package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.*;
import static calcite.game.AuthoritativeMovement.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

/** A real player strike and 20 corpse turns, native child receipts, physical MCA reopen. */
public final class StockSlimeSplitOwnerTest {
    private static final UUID PEER=new UUID(11,111);
    private static byte[] event(int id,int event){
        return PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(id,(byte)event));
    }
    private static long bits(double x){return Double.doubleToRawLongBits(x);}
    private static Snapshot player(){
        var at=new Vec3(11,64,8.5);var zero=SavedBodyMotion.REST;
        return new Snapshot(new Physics(at,zero,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,zero,0,0,0,false,0,true,false);
    }
    private static LiveItemEntities boot(LiveItemPhysics physics,ItemEntityAnvil disk,long base,AtomicInteger ids,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
        return owner;
    }
    private static void exercise(Path root,int size,long base,List<String[]> rows,PinnedVanillaRegistrySnapshot registry,SavedWorldStart save,StockScoreboardCommands board)throws Exception{
        var input=new LinkedHashMap<>(row(size,true,false).children());
        input.remove("Invulnerable");input.put("Motion",vec(SavedBodyMotion.REST));
        input.put("wasOnGround",new ByteTag((byte)1));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("LeftHanded",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var parent=rows.getFirst();int count=Integer.parseInt(parent[5]);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(C).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var drops=new java.util.concurrent.atomic.AtomicBoolean(false);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,drops::get);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();var owner=boot(physics,disk,base,ids,sounds);
            var notices=new ArrayList<byte[]>();
            if(board!=null){owner.bindResidentTeams(save.stockScoreboard());owner.bindStockMobTeamConversions(board,notices::addAll);}
            eq(owner.mobViews().size(),1);
            var tracker=new LiveResidentMobTracker(registry);
            tracker.refresh(owner,POS,10,c->true);eq(tracker.knows(1),true);
            owner.tick(List.of(C),1,2);owner.followSnowballs(PEER,111,player(),-1,-1,ResidentHostileSight.PLAIN,null,"ally");
            drops.set(true);
            eq(owner.prepareMobStrike(owner.mobTarget(1).orElseThrow(),size*size,player().position(),PEER),null);
            drops.set(false);
            var attack=owner.prepareMobStrike(owner.mobTarget(1).orElseThrow(),size*size,player().position(),PEER);
            if(attack==null)throw new AssertionError("native stock no-drop strike refused");
            attack.run();
            eq(owner.mobViews().getFirst().health(),0F);
            eq(owner.mobTarget(1).isEmpty(),true);
            var hurt=tracker.refresh(owner,POS,10,c->true);
            eq(hurt.stream().anyMatch(p->Arrays.equals(p,event(1,3))),true);
            eq(sounds.size(),1);eq(sounds.getFirst().kind().name(),"minecraft:entity.slime.death"+(size==1?"_small":""));
            eq(Float.floatToRawIntBits(sounds.getFirst().pitch()),Integer.parseUnsignedInt(parent[3]));
            eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(parent[4]));
            for(int t=1;t<20;t++){
                owner.tick(List.of(C),t+1,2);owner.flush(t+1,()->{});
                eq(owner.mobViews().size(),1);eq(ids.get(),1);
                eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(parent[4]));
                var dying=new ItemEntityAnvil(root).read(C).entities().getFirst().children();
                eq(dying.get("DeathTime"),new ShortTag((short)t));eq(dying.get("Health"),new FloatTag(0));
            }
            owner.tick(List.of(C),21,2);owner.flush(21,()->{});
            eq(owner.mobDeaths(),List.of(new LiveResidentMobs.Death(1,ID)));
            eq(owner.mobViews().size(),count);eq(ids.get(),count+1);
            var packets=tracker.refresh(owner,POS,10,c->true);
            eq(Arrays.equals(packets.getFirst(),event(1,60)),true);
            eq(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(1)));
            eq(tracker.knows(1),false);
            for(int i=2;i<=count+1;i++)eq(tracker.knows(i),true);
            var saved=new ItemEntityAnvil(root).read(C).entities();
            eq(saved.size(),count);
            if(board!=null){
                eq(count,0);eq(notices.size(),2);
                eq(Arrays.equals(notices.get(0),new PlayScoreboardPackets.ResetScore(ID.toString(),Optional.empty()).encode()),true);
                eq(PlayTeamPackets.decode(notices.get(1)),new PlayTeamPackets.Team("green",new PlayTeamPackets.RemovePlayers(List.of(ID.toString()))));
                var fields=save.stockScoreboard().data().children();var team=(CompoundTag)((ListTag)fields.get("Teams")).elements().getFirst();
                eq(team.children().get("Players"),new ListTag(8,List.of(new StringTag("ally"))));
                eq(((ListTag)fields.get("PlayerScores")).elements().size(),1);
            }
            for(int n=0;n<count;n++){
                var v=owner.mobViews().get(n);var r=rows.get(n+1);
                eq(v.entity(),Integer.parseInt(r[3]));eq(v.uuid(),new UUID(Long.parseLong(r[4]),Long.parseLong(r[5])));
                eq(v.slimeSize(),size/2);eq(v.health(),(float)((size/2)*(size/2)));
                eq(bits(v.position().x()),Long.parseUnsignedLong(r[6]));eq(v.position().y(),64.5);
                eq(bits(v.position().z()),Long.parseUnsignedLong(r[7]));eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(r[8]));
                eq(owner.bodyRandomState(v.uuid()).orElseThrow().seed(),Long.parseLong(r[9]));
                var tag=saved.get(n).children();eq(tag.get("Pos"),vec(v.position()));eq(tag.get("Motion"),vec(SavedBodyMotion.REST));
                eq(tag.get("NoAI"),new ByteTag((byte)1));eq(tag.get("LeftHanded"),new ByteTag((byte)1));
                eq(tag.get("PersistenceRequired"),new ByteTag((byte)1));eq(tag.get("wasOnGround"),new ByteTag((byte)0));
            }
            // Actual cold holder, not a direct row decoder. The adjacent saved
            // NoAI children must be re-admitted and keep their physical rows.
            var cold=boot(physics,new ItemEntityAnvil(root),base,new AtomicInteger(),new ArrayList<>());
            eq(cold.mobViews().size(),count);
            cold.tick(List.of(C),22,2);cold.flush(22,()->{});
            eq(new ItemEntityAnvil(root).read(C).entities(),saved);
            eq(cold.mobViews().size(),count);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("slime-split");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockSlimeSplitOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-split-source.tsv"))))){
            var all=reader.lines().map(l->l.split(" ")).toList();
            for(int size:List.of(1,2,3,4))for(long base:List.of(155L,901L,1098L)){
                var chosen=all.stream().filter(l->Integer.parseInt(l[1])==size&&Long.parseLong(l[2])==base).toList();
                try{exercise(root.resolve(size+"-"+base),size,base,chosen,registry,null,null);}catch(Throwable t){throw new AssertionError("size="+size+" base="+base,t);}
            }
            var worldDir=Files.createDirectory(root.resolve("tiny-world"));
            calcite.world.SavedWorldStartTest.setUp(worldDir);
            CompoundTag prior;
            try(var save=SavedWorldStart.open(worldDir)){
                StockSlimeActiveSplitOwnerTest.setupBoard(save);
                var board=StockScoreboardCommands.open(save);
                var chosen=all.stream().filter(l->Integer.parseInt(l[1])==1&&Long.parseLong(l[2])==155L).toList();
                exercise(root.resolve("team-tiny"),1,155,chosen,registry,save,board);
                prior=save.stockScoreboard().data();
            }
            try(var reopened=SavedWorldStart.open(worldDir)){eq(reopened.stockScoreboard().data(),prior);}
        }finally{try(var s=Files.walk(root)){for(var p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("13 native no-drop slime corpses and 260 death turns; child constructors, cold physical groups and tiny scoreboard cleanup matched");
    }
}
