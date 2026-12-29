package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.*;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native plain farm summon in a real held ordinary world: physical constructor
 * reservations, level and body streams, live tracking and cold sidecar reopen. */
public final class StockSummonCommandOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0),EAST=new ChunkPos(1,0),WEST=new ChunkPos(-1,0);
    private static final Set<ChunkPos> ADMITTED=Set.of(CENTER,EAST,WEST);
    private static final List<String> TYPES=List.of("minecraft:chicken","minecraft:cow","minecraft:mooshroom","minecraft:pig","minecraft:sheep");
    private record Expected(UUID uuid,String name,Vec3 pos,StockFarmSpawn traits,int egg){}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static String readSlots(TicketedStockLevel level){
        return String.join("",level.residentReadStatusSlots().stream().map(s->s.key()+":"+s.status()+",").toList());
    }
    private static String key(List<byte[]> packets)throws IOException{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static final class Access implements PreparedCohortService.CommandAccess{
        final ArrayList<byte[]> admins=new ArrayList<>();
        @Override public boolean give(List<UUID> targets,ScalarItemStacks.Stack item,int count){throw new AssertionError("not give");}
        @Override public void notifyAdmins(UUID source,byte[] packet){admins.add(packet);}
    }
    private static StockFarmSpawn expectedTraits(String type,WorldgenRandom.Legacy r){
        String variant=null,sound=null;int color=0;
        if(type.equals("minecraft:cow")||type.equals("minecraft:pig")||type.equals("minecraft:chicken")){
            eq(r.nextInt(1),0);variant="minecraft:temperate";
            sound=switch(type){
                case "minecraft:cow"->List.of("minecraft:classic","minecraft:moody").get(r.nextInt(2));
                case "minecraft:pig"->List.of("minecraft:big","minecraft:classic","minecraft:mini").get(r.nextInt(3));
                default->List.of("minecraft:classic","minecraft:picky").get(r.nextInt(2));
            };
        }else if(type.equals("minecraft:sheep")){
            int pick=r.nextInt(100);
            color=pick<5?15:pick<10?7:pick<15?8:pick<18?12:r.nextInt(500)<499?0:6;
        }
        double bonus=.11485000000000001*(r.nextDouble()-r.nextDouble());
        return new StockFarmSpawn(variant,sound,color,false,bonus,r.nextFloat()<.05f);
    }
    private static int last(StockEntityIds ids){try(var receipt=ids.reserve()){int n=receipt.last();receipt.commit(n);return n;}}
    private static Expected exactSpawn(String cmd,String type,Vec3 pos,PreparedCohortService.Player p,
            PreparedCohortService.TicketedWorld owner,LiveItemEntities items,SavedWorldStart save,
            StockEntityIds ids,StockLevelRandom levelRandom,Access access)throws Exception{
        var before=save.stockConstructorSeeds().snapshot();
        int previous=last(ids);
        var nativeLevel=WorldgenRandom.Legacy.fromState(levelRandom.snapshot());
        var traits=expectedTraits(type,nativeLevel);
        var packets=(cmd.startsWith("execute ")?StockExecuteCommand.execute(cmd,2,true,p,List.of(p),owner,
                (nested,who,players)->StockSummonCommand.execute(nested,2,true,who,players,owner,access)):
                StockSummonCommand.execute(cmd,2,true,p,List.of(p),owner,access)).orElseThrow();
        eq(key(packets),"commands.summon.success");eq(last(ids),previous+1);
        var after=save.stockConstructorSeeds().snapshot();
        if(before.base()==null&&before.next()!=0)eq(after.next(),before.next()+RegionCounters.GOLDEN);
        long seed=after.base()!=null?RegionCounters.mix(after.base()^last(ids)):RegionCounters.mix(after.next());
        var raw=new WorldgenRandom.Legacy(seed);
        var uuid=ResidentBodyRandom.uuid(raw);
        raw.nextFloat(); // native constructor body yaw, then load_empty resets pose
        int egg=type.equals("minecraft:chicken")?6000+raw.nextInt(6000):0;
        eq(items.bodyRandomState(uuid).orElseThrow(),raw.snapshot());
        eq(levelRandom.snapshot(),nativeLevel.snapshot());
        var view=items.mobViews().stream().filter(v->v.uuid().equals(uuid)).findFirst().orElseThrow();
        eq(view.entity(),last(ids));eq(view.type(),type);eq(view.position(),pos);eq(view.yaw(),0f);eq(view.pitch(),0f);
        eq(view.ground(),false);eq(view.baby(),false);eq(view.color(),traits.color());
        if(traits.variant()!=null){eq(view.appearance().variant(),traits.variant());eq(view.appearance().sound(),traits.sound());}
        return new Expected(uuid,type,pos,traits,egg);
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var readRows=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockSummonCommandOwnerTest.class.getResourceAsStream("stock-summon-reads-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList())
                readRows.add(line.substring(line.indexOf('|')+1));
        }
        eq(readRows.size(),6);
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var root=Files.createTempDirectory("stock-farm-summon");var world=root.resolve("world");
        var rows=new ArrayList<Expected>();
        try{
            StockWorldInitializer.createFlat(world,assets,42);
            try(var save=SavedWorldStart.open(world)){
                save.registry(registry);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    var ids=new StockEntityIds();owner.bindEntityIds(ids,12345L);
                    owner.bindFunctionRunner(ignored->{});
                    owner.setGameRule("spawn_mobs",0);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();for(var at:ADMITTED)items.activate(at);
                        if(!items.stockFarmSummonAvailable())throw new AssertionError("ordinary held constructor gate");
                        var p=StockLocalCommandInputTest.player(new Vec3(4.5,-55,4.5),0,0);
                        var access=new Access();var levelRandom=(StockLevelRandom)owner.commandLootRandom(DIM).orElseThrow();
                        var before=levelRandom.snapshot();var seeds=save.stockConstructorSeeds().snapshot();
                        int idBefore=last(ids);
                        var result=StockSummonSuggestions.suggestions(new PlayCommandSuggestions.Request(5,"/summon "),2,()->StockSummonCommand.available(owner,DIM)).orElseThrow();
                        eq(result.suggestions(),TYPES);eq(result.start(),8);eq(result.tooltipKeys().size(),5);
                        var wire=new PacketReader(result.encode());
                        eq(wire.varInt(),PlayCommandSuggestions.RESPONSE);eq(wire.varInt(),5);eq(wire.varInt(),8);eq(wire.varInt(),0);eq(wire.varInt(),5);
                        for(int n=0;n<TYPES.size();n++){
                            String key="entity."+TYPES.get(n).replace(':','.');
                            eq(result.tooltipKeys().get(n),key);eq(wire.string(32767),TYPES.get(n));eq(wire.bool(),true);
                            eq(NbtCodec.readNetwork(wire,NbtCodec.DEFAULT_LIMITS),new CompoundTag(Map.of("translate",new StringTag(key))));
                        }
                        wire.finish();
                        eq(StockSummonSuggestions.suggestions(new PlayCommandSuggestions.Request(5,"/summon zombie "),2,()->true),Optional.empty());
                        eq(StockSummonSuggestions.suggestions(new PlayCommandSuggestions.Request(5,"/summon "),1,()->{throw new AssertionError("lookup");}),Optional.empty());
                        eq(StockSummonSuggestions.suggestions(new PlayCommandSuggestions.Request(5,"/summon "),2,()->false),Optional.empty());
                        for(String invalid:List.of("summon zombie","summon cow 1 2 3 {}","summon cow ~ ~1e2 ~"))
                            eq(StockSummonCommand.execute(invalid,2,true,p,List.of(p),owner,access),Optional.empty());
                        eq(StockSummonCommand.execute("summon cow",1,true,p,List.of(p),owner,access),Optional.empty());
                        eq(levelRandom.snapshot(),before);eq(save.stockConstructorSeeds().snapshot(),seeds);eq(last(ids),idBefore);
                        level.settleBetweenTicks();level.clearResidentReadSlots();
                        var heldBefore=new HashMap<ChunkPos,Long>();
                        for(var at:ADMITTED)heldBefore.put(at,level.fullResidencyOrder(at));
                        var admittedBefore=items.loadedColumns();
                        eq(readSlots(level),"");
                        var positions=new int[]{4,20,6,-10,24};
                        for(int n=0;n<TYPES.size();n++){
                            String type=TYPES.get(n);
                            String partial="/summon "+type.substring(10);
                            var pick=StockSummonSuggestions.suggestions(new PlayCommandSuggestions.Request(6,partial),2,()->true).orElseThrow();
                            eq(pick.suggestions(),List.of(type));
                            String selected=partial.substring(1,pick.start())+pick.suggestions().getFirst();
                            int x=positions[n];
                            rows.add(exactSpawn(selected+" "+x+" -55 4",type,new Vec3(x+.5,-55,4.5),p,owner,items,save,ids,levelRandom,access));
                            eq(readSlots(level),readRows.get(n));
                        }
                        rows.add(exactSpawn("execute positioned 10 -55 5 run summon minecraft:pig","minecraft:pig",
                                new Vec3(10.5,-55,5.5),p,owner,items,save,ids,levelRandom,access));
                        eq(readSlots(level),readRows.get(5));
                        eq(access.admins.size(),6);
                        // Existing resident tracker, not a new packet-only spawn path.
                        var tracker=new LiveResidentMobTracker(registry);
                        var packets=tracker.refresh(items,p.motion().position(),16,ADMITTED::contains);
                        var spawns=new HashMap<UUID,PlayEntityPackets.Spawn>();
                        int spawnPacket=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"add_entity");
                        for(var packet:packets)if(new PacketReader(packet).varInt()==spawnPacket){
                            var body=(PlayEntityPackets.Spawn)PlayEntityPackets.read(packet);spawns.put(body.uuid(),body);
                        }
                        for(var e:rows){var spawn=spawns.get(e.uuid);if(spawn==null)throw new AssertionError("no live tracked entity "+e);
                            eq(spawn.type(),StatisticRegistry.VANILLA_26_4_1.entityTypeId(e.name));}
                        eq(tracker.refresh(items,p.motion().position(),16,ADMITTED::contains),List.of());
                        var beforeFail=levelRandom.snapshot();int beforeId=last(ids);var readsBeforeFail=readSlots(level);
                        eq(key(StockSummonCommand.execute("summon cow 100000 -55 100000",2,true,p,List.of(p),owner,access).orElseThrow()),"commands.summon.failed");
                        eq(levelRandom.snapshot(),beforeFail);eq(last(ids),beforeId);
                        eq(key(StockSummonCommand.execute("summon pig 4 999 4",2,true,p,List.of(p),owner,access).orElseThrow()),"commands.summon.failed");
                        eq(levelRandom.snapshot(),beforeFail);eq(last(ids),beforeId);eq(readSlots(level),readsBeforeFail);
                        level.settleBetweenTicks();
                        eq(items.loadedColumns(),admittedBefore);
                        for(var at:ADMITTED){
                            eq(level.fullResidencyOrder(at),heldBefore.get(at));
                            eq(level.hasReadTicket(at,33),false);eq(level.hasReadTicket(at,36),false);
                        }
                    }finally{for(var h:holds)h.close();}
                }
            }
            var disk=new ItemEntityAnvil(world.resolve("dimensions/minecraft/overworld/entities"));
            for(var e:rows){
                var all=disk.read(ChunkPos.containing(e.pos.x(),e.pos.z())).entities();
                var row=all.stream().filter(c->e.uuid.equals(calcite.game.EntityUuids.read(c.children().get("UUID")))).findFirst().orElseThrow();
                eq(row.children().get("id"),new StringTag(e.name));
                eq(((ListTag)row.children().get("Pos")).elements(),List.of(new DoubleTag(e.pos.x()),new DoubleTag(e.pos.y()),new DoubleTag(e.pos.z())));
                if(e.name.equals("minecraft:chicken"))eq(row.children().get("EggLayTime"),new IntTag(e.egg));
                if(e.name.equals("minecraft:sheep"))eq(row.children().get("Color"),new ByteTag((byte)e.traits.color()));
                var attributes=((ListTag)row.children().get("attributes")).elements();
                var follow=attributes.stream().filter(v->v instanceof CompoundTag a&&new StringTag("minecraft:follow_range").equals(a.children().get("id"))).findFirst().orElseThrow();
                var mods=(ListTag)((CompoundTag)follow).children().get("modifiers");
                eq(((CompoundTag)mods.elements().getFirst()).children().get("amount"),new DoubleTag(e.traits.followBonus()));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withStockSummon(StockCommandTree.player(2),2,true)));
        var kind=tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.suggestion().map(s->s.kind()==2).orElse(false)).findFirst().orElseThrow();
        eq(kind.children().size(),1);
        if(StockCommandTree.withStockSummon(StockCommandTree.player(1),1,true).nodes().stream().anyMatch(n->n.kind().equals(new CommandTreePacket.Literal("summon"))))throw new AssertionError("ordinary tree");
        System.out.println("stock plain summon five farm types: native kind2 NBT tooltips, one constructor receipt each, exact level/body RNG, live resident views and six cold Anvil rows (five types + nested execute), six actual tracked spawn packets; six native CAL-3165 no-load FULL/BIOMES cache traces across three held columns, no new tickets, unsupported/permission/unloaded controls");
    }
}
