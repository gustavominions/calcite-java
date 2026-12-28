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
public final class StockSlimeActiveSplitOwnerTest {
    private static final UUID PEER=new UUID(11,111);
    private static byte[] event(int id,int event){
        return PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(id,(byte)event));
    }
    private static long bits(double x){return Double.doubleToRawLongBits(x);}
    private static void groupTouch(LiveItemEntities cold,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var a=cold.mobViews().get(0);var b=cold.mobViews().get(1);
        var at=new Vec3((a.position().x()+b.position().x())/2,a.position().y(),a.position().z()-.52F-.3F-.2);
        var geo=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot state,Aabb area,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot state,BlockPos p){return true;}
        };
        var motion=new AuthoritativeMovement(new MovementCollisionWorld(geo),at,new Angles(0,0));
        motion.markLoaded();motion.updatePhysics(new Physics(at,SavedBodyMotion.REST,true,false,false,false,null,false));
        cold.followSnowballs(PEER,111,motion.snapshot(),-1,-1,ResidentHostileSight.PLAIN,null,"ally");
        var offered=cold.stockSlimeContacts(PEER,111,motion.snapshot());
        eq(offered.stream().map(LiveResidentMobs.Attack::attacker).toList(),List.of(a.entity(),b.entity()));
        var rng=WorldgenRandom.Legacy.fromState(cold.bodyRandomState(a.uuid()).orElseThrow());
        var untouched=cold.bodyRandomState(b.uuid()).orElseThrow();rng.nextFloat();rng.nextFloat();
        var inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.ingress().attach();
        var vitals=new StockPlayVitals(null);var damage=new LiveMobDamage();damage.bindPlayer(PEER);
        eq(damage.tick(cold,motion,vitals,inventory,registry,111,2,true,p->{}).isEmpty(),false);
        eq(vitals.health(),18F);
        eq(cold.bodyRandomState(a.uuid()).orElseThrow(),rng.snapshot());
        eq(cold.bodyRandomState(b.uuid()).orElseThrow(),untouched);
    }
    private static Snapshot player(){
        var at=new Vec3(11,64,8.5);var zero=SavedBodyMotion.REST;
        return new Snapshot(new Physics(at,zero,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,zero,0,0,0,false,0,true,false);
    }
    private static LiveItemEntities boot(LiveItemPhysics physics,ItemEntityAnvil disk,long base,AtomicInteger ids,List<ResidentIdleAmbient.Sound> sounds,
                                         StockBlockLoot loot,StockLevelRandom levelRandom)throws Exception{
        var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        if(loot!=null)owner.bindStockSlimeDeathLoot(loot,()->levelRandom.nextInt(40));
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
        return owner;
    }
    static void exercise(Path root,int size,long base,List<String[]> rows,PinnedVanillaRegistrySnapshot registry,SavedWorldStart save,StockScoreboardCommands board,StockBlockLoot loot,StockLevelRandom levelRandom)throws Exception{
        var input=new LinkedHashMap<>(row(size,true,false).children());
        input.remove("Invulnerable");input.remove("NoAI");input.put("Motion",vec(SavedBodyMotion.REST));
        input.put("wasOnGround",new ByteTag((byte)1));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("LeftHanded",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var corpse=rows.stream().filter(r->r[0].equals("p")).toList();
        var births=rows.stream().filter(r->r[0].equals("c")).toList();
        var frames=rows.stream().filter(r->r[0].equals("t")).toList();
        int count=births.size();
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
            var drops=new java.util.concurrent.atomic.AtomicBoolean(loot!=null);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,drops::get);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();var owner=boot(physics,disk,base,ids,sounds,loot,levelRandom);
            var teamPackets=new ArrayList<byte[]>();
            if(board!=null){owner.bindResidentTeams(save.stockScoreboard());owner.bindStockMobTeamConversions(board,teamPackets::addAll);}
            eq(owner.mobViews().size(),1);
            var tracker=new LiveResidentMobTracker(registry);
            tracker.refresh(owner,POS,10,c->true);eq(tracker.knows(1),true);
            owner.followSnowballs(PEER,111,player(),-1,-1,ResidentHostileSight.PLAIN,null,"ally");
            if(loot==null){
                drops.set(true);
                eq(owner.prepareMobStrike(owner.mobTarget(1).orElseThrow(),size*size,player().position(),PEER),null);
                drops.set(false);
            }
            var attack=owner.prepareMobStrike(owner.mobTarget(1).orElseThrow(),size*size,player().position(),PEER);
            if(attack==null)throw new AssertionError("native stock no-drop strike refused");
            attack.run();
            int rewards=0;
            if(loot!=null){
                var levelRow=rows.stream().filter(r->r[0].equals("r")).findFirst().orElseThrow();
                eq(levelRandom.snapshot().seed(),Long.parseLong(levelRow[4]));
                eq(owner.views().size(),0);eq(owner.orbViews().size(),2);rewards=2;
                for(var r:rows.stream().filter(r->r[0].equals("o")).toList()){
                    int id=Integer.parseInt(r[3]);var orb=owner.orbViews().stream().filter(v->v.entity()==id).findFirst().orElseThrow();
                    eq(orb.uuid(),new UUID(Long.parseLong(r[5]),Long.parseLong(r[6])));
                    eq(orb.value(),Integer.parseInt(r[4]));eq(Float.floatToRawIntBits(orb.yaw()),Integer.parseUnsignedInt(r[7]));
                    eq(bits(orb.velocity().x()),Long.parseUnsignedLong(r[8]));eq(bits(orb.velocity().y()),Long.parseUnsignedLong(r[9]));
                    eq(bits(orb.velocity().z()),Long.parseUnsignedLong(r[10]));eq(owner.bodyRandomState(orb.uuid()).orElseThrow().seed(),Long.parseLong(r[11]));
                }
            }
            eq(owner.mobViews().getFirst().health(),0F);
            eq(owner.mobTarget(1).isEmpty(),true);
            var hurt=tracker.refresh(owner,POS,10,c->true);
            eq(hurt.stream().anyMatch(p->Arrays.equals(p,event(1,3))),true);
            eq(sounds.size(),1);eq(sounds.getFirst().kind().name(),"minecraft:entity.slime.death"+(size==1?"_small":""));
            eq(Float.floatToRawIntBits(sounds.getFirst().pitch()),Integer.parseUnsignedInt(corpse.getFirst()[13]));
            for(int t=1;t<20;t++){
                owner.tick(List.of(C),t,2);owner.flush(t,()->{});
                eq(owner.mobViews().size(),1);eq(ids.get(),1+rewards);
                String[] r=corpse.get(t-1);var v=owner.mobViews().getFirst();
                var actual=new double[]{v.position().x(),v.position().y(),v.position().z(),v.velocity().x(),v.velocity().y(),v.velocity().z()};
                for(int k=0;k<actual.length;k++)eq(bits(actual[k]),Long.parseUnsignedLong(r[4+k]));
                eq(v.ground(),Boolean.valueOf(r[10]));
                eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(r[12]));
                var dying=new ItemEntityAnvil(root).read(C).entities().stream().filter(row->ID.equals(EntityUuids.read(row.children().get("UUID")))).findFirst().orElseThrow().children();
                eq(dying.get("DeathTime"),new ShortTag((short)t));eq(dying.get("Health"),new FloatTag(0));
                eq(bits(((DoubleTag)dying.get("fall_distance")).value()),Long.parseUnsignedLong(r[11]));
            }
            owner.tick(List.of(C),20,2);owner.flush(20,()->{});
            eq(owner.mobDeaths(),List.of(new LiveResidentMobs.Death(1,ID)));
            eq(owner.mobViews().size(),count);eq(ids.get(),count+1+rewards);
            var packets=tracker.refresh(owner,POS,10,c->true);
            eq(Arrays.equals(packets.getFirst(),event(1,60)),true);
            eq(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(1)));
            eq(tracker.knows(1),false);
            for(int i=2+rewards;i<=count+1+rewards;i++)eq(tracker.knows(i),true);
            var saved=new ItemEntityAnvil(root).read(C).entities().stream().filter(row->new StringTag(StockSavedSlime.ID).equals(row.children().get("id"))).toList();
            eq(saved.size(),count);
            if(board!=null)checkConvertedTeam(save,board,owner,teamPackets);
            for(int n=0;n<count;n++){
                var v=owner.mobViews().get(n);var r=births.get(n);
                eq(v.entity(),Integer.parseInt(r[3]));eq(v.uuid(),new UUID(Long.parseLong(r[4]),Long.parseLong(r[5])));
                eq(v.slimeSize(),size/2);eq(v.health(),(float)((size/2)*(size/2)));
                eq(bits(v.position().x()),Long.parseUnsignedLong(r[6]));eq(bits(v.position().y()),Long.parseUnsignedLong(r[7]));
                eq(bits(v.position().z()),Long.parseUnsignedLong(r[8]));eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(r[9]));
                eq(owner.bodyRandomState(v.uuid()).orElseThrow().seed(),Long.parseLong(r[10]));
                var tag=saved.get(n).children();eq(tag.get("Pos"),vec(v.position()));eq(tag.get("Motion"),vec(SavedBodyMotion.REST));
                eq(tag.get("NoAI"),null);eq(tag.get("LeftHanded"),new ByteTag((byte)1));
                eq(tag.get("PersistenceRequired"),new ByteTag((byte)1));eq(tag.get("wasOnGround"),new ByteTag((byte)0));
            }
            if(size==4){
                var probe=boot(physics,new ItemEntityAnvil(root),base,new AtomicInteger(),new ArrayList<>(),loot,levelRandom);
                if(board!=null){probe.bindResidentTeams(save.stockScoreboard());probe.bindStockMobTeamConversions(board,ignored->{});}
                groupTouch(probe,registry);
            }
            // Real siblings advance in insertion-order, pushing each other
            // after their individual body turns. Compare the post-round raw bits.
            int nativePushes=Integer.parseInt(rows.stream().filter(r->r[0].equals("n")).findFirst().orElseThrow()[3]);
            if(nativePushes<=0)throw new AssertionError("native group never pushed");
            for(int t=1;t<=16;t++){
                owner.tick(List.of(C),20+t,2);owner.flush(20+t,()->{});
                eq(owner.mobViews().size(),count);
                for(int n=0;n<count;n++){
                    var v=owner.mobViews().get(n);var r=frames.get((t-1)*count+n);
                    eq(v.entity(),Integer.parseInt(r[4]));
                    double[] actual={v.position().x(),v.position().y(),v.position().z(),v.velocity().x(),v.velocity().y(),v.velocity().z()};
                    for(int k=0;k<actual.length;k++)if(bits(actual[k])!=Long.parseUnsignedLong(r[5+k]))throw new AssertionError("child tick="+t+" id="+v.entity()+" axis="+k+" actual="+actual[k]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(r[5+k])));
                    eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(r[11]));eq(v.ground(),Boolean.valueOf(r[12]));
                    eq(owner.bodyRandomState(v.uuid()).orElseThrow().seed(),Long.parseLong(r[14]));
                }
            }
            var before=new ItemEntityAnvil(root).read(C).entities();
            var cold=boot(physics,new ItemEntityAnvil(root),base,new AtomicInteger(),new ArrayList<>(),loot,levelRandom);
            if(board!=null){cold.bindResidentTeams(save.stockScoreboard());cold.bindStockMobTeamConversions(board,ignored->{});}
            eq(cold.mobViews().size(),count);
            for(int n=0;n<count;n++)eq(cold.mobViews().get(n).position(),owner.mobViews().get(n).position());
            cold.tick(List.of(C),37,2);cold.flush(37,()->{});
            eq(cold.mobViews().size(),count);
            eq(new ItemEntityAnvil(root).read(C).entities().size(),before.size());
        }
    }
    private static void checkConvertedTeam(SavedWorldStart save,StockScoreboardCommands board,LiveItemEntities owner,List<byte[]> packets)throws Exception{
        var expected=new ArrayList<PlayTeamPackets.Team>();
        var children=owner.mobViews();
        for(int i=0;i<children.size();i++){
            expected.add(new PlayTeamPackets.Team("green",new PlayTeamPackets.AddPlayers(List.of(children.get(i).uuid().toString()))));
            if(i==0)expected.add(new PlayTeamPackets.Team("green",new PlayTeamPackets.RemovePlayers(List.of(ID.toString()))));
        }
        eq(packets.size(),expected.size()+1);
        for(int i=0;i<expected.size();i++)eq(PlayTeamPackets.decode(packets.get(i)),expected.get(i));
        eq(Arrays.equals(packets.getLast(),new PlayScoreboardPackets.ResetScore(ID.toString(),Optional.empty()).encode()),true);
        var raw=save.stockScoreboard().data().children();
        var team=(CompoundTag)((ListTag)raw.get("Teams")).elements().getFirst();
        var members=((ListTag)team.children().get("Players")).elements();
        var expectedMembers=new HashSet<Tag>();expectedMembers.add(new StringTag("ally"));
        for(var v:children)expectedMembers.add(new StringTag(v.uuid().toString()));
        eq(new HashSet<>(members),expectedMembers);
        eq(((ListTag)raw.get("PlayerScores")).elements().size(),1);
        var score=(CompoundTag)((ListTag)raw.get("PlayerScores")).elements().getFirst();
        eq(score.children().get("Name"),new StringTag("ally"));
        // Existing board instance's join snapshot, no stale command projection.
        var finalJoin=board.joinSnapshot();
        var teamJoin=finalJoin.stream().map(p->{try{return PlayTeamPackets.decode(p);}catch(IOException ignored){return null;}})
                .filter(Objects::nonNull).filter(t->t.name().equals("green")).findFirst().orElseThrow();
        eq(new HashSet<>(((PlayTeamPackets.Add)teamJoin.action()).players()),expectedMembers.stream().map(t->((StringTag)t).value()).collect(java.util.stream.Collectors.toSet()));
    }
    static void setupBoard(SavedWorldStart save)throws Exception{
        var owner=save.stockScoreboard();var before=owner.data();
        var objective=new CompoundTag(Map.of("Name",new StringTag("score"),"CriteriaName",new StringTag("dummy"),"DisplayName",new StringTag("score"),"RenderType",new StringTag("integer")));
        var rows=List.<Tag>of(new CompoundTag(Map.of("Name",new StringTag(ID.toString()),"Objective",new StringTag("score"),"Score",new IntTag(9))),
                new CompoundTag(Map.of("Name",new StringTag("ally"),"Objective",new StringTag("score"),"Score",new IntTag(4))));
        var team=new CompoundTag(Map.of("Name",new StringTag("green"),"Players",new ListTag(8,List.of(new StringTag(ID.toString()),new StringTag("ally")))));
        var fields=new LinkedHashMap<>(before.children());fields.put("Objectives",new ListTag(10,List.of(objective)));
        fields.put("PlayerScores",new ListTag(10,rows));fields.put("DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("score"))));
        fields.put("Teams",new ListTag(10,List.of(team)));owner.checkpoint(before,new CompoundTag(fields));
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("slime-split");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockSlimeActiveSplitOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-active-split-source.tsv"))))){
            var all=reader.lines().map(l->l.split(" ")).toList();
            for(int size:List.of(2,4))for(long base:List.of(155L,901L,1098L)){
                var chosen=all.stream().filter(l->Integer.parseInt(l[1])==size&&Long.parseLong(l[2])==base).toList();
                try{exercise(root.resolve(size+"-"+base),size,base,chosen,registry,null,null,null,null);}catch(Throwable t){throw new AssertionError("size="+size+" base="+base,t);}
            }
            var worldDir=Files.createDirectory(root.resolve("world"));
            calcite.world.SavedWorldStartTest.setUp(worldDir);
            CompoundTag beforeClose;
            try(var save=SavedWorldStart.open(worldDir)){
                setupBoard(save);
                var board=StockScoreboardCommands.open(save);
                var chosen=all.stream().filter(l->Integer.parseInt(l[1])==4&&Long.parseLong(l[2])==155L).toList();
                exercise(root.resolve("team-4-155"),4,155,chosen,registry,save,board,null,null);
                beforeClose=save.stockScoreboard().data();
            }
            try(var reopened=SavedWorldStart.open(worldDir)){eq(reopened.stockScoreboard().data(),beforeClose);}
        }finally{try(var s=Files.walk(root)){for(var p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("7 active no-drop slime deaths including committed team conversion, 304 grouped travel/push frames, 4 ordered touch/cooldown cuts, physical child and scoreboard cold reopen");
    }
}
