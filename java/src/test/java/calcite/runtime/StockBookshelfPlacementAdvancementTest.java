package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native selected condition results and actual already-admitted stock comparator placement. */
public final class StockBookshelfPlacementAdvancementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String ID="minecraft:adventure/read_power_of_chiseled_bookshelf",DIM="minecraft:overworld";
    private static final long NOW=1760000000000L;
    private static final int SHELF=R.blockStates().decode(new StringTag("minecraft:chiseled_bookshelf")),STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void eq(Object expected,Object got){if(!Objects.equals(expected,got))throw new AssertionError(expected+" != "+got);}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static String resource(String file)throws Exception{
        try(var in=Objects.requireNonNull(StockBookshelfPlacementAdvancementTest.class.getResourceAsStream(file))){return new String(in.readAllBytes(),StandardCharsets.UTF_8);}
    }
    private static StockPlacedAdvancements.Plan plan(StockAdvancementCatalog catalog,String criterion){
        var row=catalog.triggeredBy("minecraft:placed_block").stream().filter(x->x.definition().id().equals(ID)&&x.criterion().name().equals(criterion)).findFirst().orElseThrow();
        return Objects.requireNonNull(catalog.placedPlan(row.criterion().conditions()),"verified source plan absent");
    }
    private static void nativeTrace(StockAdvancementCatalog catalog)throws Exception{
        var shelf=plan(catalog,"chiseled_bookshelf");var comparator=plan(catalog,"comparator");int rows=0,shelves=0,comparators=0;
        for(String line:resource("stock-bookshelf-placement-native.tsv").split("\n")){
            var f=line.split("\t",-1);var at=new BlockPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]));
            int state=Integer.parseInt(f[4]);var held=new HashMap<BlockPos,Integer>();held.put(at,state);
            if(!f[5].equals("-"))for(String cell:f[5].split(";")){
                var v=cell.split(",");held.put(at.offset(Integer.parseInt(v[0]),0,Integer.parseInt(v[1])),Integer.valueOf(v[2]));
            }
            var view=(java.util.function.Function<BlockPos,OptionalInt>)p->{
                check(p.y()==at.y()&&Math.abs(p.x()-at.x())+Math.abs(p.z()-at.z())==1,"non-neighbor query");
                var v=held.get(p);return v==null?OptionalInt.empty():OptionalInt.of(v);
            };
            boolean sb=shelf.holds(state,at,view),cp=comparator.holds(state,at,view);
            eq(Boolean.parseBoolean(f[6]),sb);eq(Boolean.parseBoolean(f[7]),cp);
            if(sb)shelves++;if(cp)comparators++;rows++;
        }
        eq(42,rows);eq(8,shelves);eq(8,comparators);
        // Exact source declarations alone can be selected: an identical synthetic/override
        // catalog cannot bind the passive owner, and the unimplemented heart family stays out.
        var def=catalog.definition(ID);var unverified=new StockAdvancementCatalog(Map.of(ID,def),Map.of());
        for(var c:def.criteria())eq(null,unverified.placedPlan(c.conditions()));
        for(var c:catalog.definition("minecraft:adventure/heart_transplanter").criteria())eq(null,catalog.placedPlan(c.conditions()));
        System.out.println("42 native passive scenes, 84 predicate decisions, 8+8 directional/mode positives; selected stock exact, unknown/custom refused");
    }
    private static void place(LiveBlockUseIngress input,BlockPos support,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,support.pack(),PlayerBlockUse.Face.UP.ordinal(),
                .5f,1.f,.5f,false,false,sequence)),ignored->{},p->p.equals(CENTER));
    }
    private static void persist(PlayerProgressFiles files,PlayerAdvancementLedger ledger,UUID player,byte[] expected,Map<UUID,byte[]> physical)throws Exception{
        byte[] actual=Objects.requireNonNull(ledger.snapshot(),"missing completed criterion");
        eq(HexFormat.of().formatHex(expected),HexFormat.of().formatHex(actual));
        var receipts=new ArrayList<byte[]>();files.saveAdvancementsSnapshot(player,actual,receipts::add);
        eq(1,receipts.size());check(Arrays.equals(actual,receipts.getFirst()),"player write receipt differs");physical.put(player,actual);
    }
    private static BlockPos origin(int i){return i<4?new BlockPos(3+(i%2)*9,80,3+(i/2)*9):new BlockPos(7+(i-4)*3,80,8);}
    private static BlockPos shelfAt(int i){
        int[] dx={0,1,0,-1},dz={-1,0,1,0};int f=i%4;
        return origin(i).offset(dx[f]*(i==4?-1:1),0,dz[f]*(i==4?-1:1));
    }
    /** Supply canonical already-saved bookshelf input, before any live world owner opens.
     * The live editor deliberately cannot create this block entity, and is not changed here. */
    private static void seedShelves(Path root)throws Exception{
        try(var region=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),0,0,true)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var section=doc.section(5).orElseThrow();
            var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
            var entities=new ArrayList<Tag>(((ListTag)doc.tag().children().get("block_entities")).elements());
            for(int i=0;i<6;i++){
                var at=shelfAt(i);eq(0,palette.get(at.x()&15,at.y()&15,at.z()&15));palette.set(at.x()&15,at.y()&15,at.z()&15,SHELF);
                entities.add(new CompoundTag(Map.of("id",new StringTag("minecraft:chiseled_bookshelf"),"x",new IntTag(at.x()),"y",new IntTag(at.y()),"z",new IntTag(at.z()),
                        "Items",new ListTag(0,List.of()),"last_interacted_slot",new IntTag(-1))));
            }
            doc=doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("block_entities",new ListTag(10,entities));fields.put("isLightOn",new ByteTag((byte)0));
            doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,123);
        }
    }
    private static void actual(StockAdvancementCatalog catalog,PinnedVanillaRegistrySnapshot registry,Path assets,Map<String,byte[]> nativeGrant)throws Exception{
        var tmp=Files.createTempDirectory("stock-bookshelf-placement");var root=tmp.resolve("world");
        var physical=new LinkedHashMap<UUID,byte[]>();var savedStates=new LinkedHashMap<BlockPos,Integer>();
        try{
            StockWorldInitializer.createFlat(root,assets,42);seedShelves(root);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var publications=new LiveBlockPublications();
                try(var world=LocatorStockWorldFixture.factory(assets,registry,publications,new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);
                    var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var hooks=world.liveHooks(DIM).orElseThrow();var live=hooks.world();var files=new PlayerProgressFiles(root);
                        String[] facings={"north","east","south","west"};
                        for(int i=0;i<6;i++){
                            int facing=i%4;
                            var at=origin(i);
                            var support=at.offset(0,-1,0);
                            // Only the already-supported comparator placement is exercised. Its shelf
                            // neighbor is an ordinary saved stock block, not a new player place route.
                            var shelfAt=shelfAt(i);
                            check(live.replace(support,STONE).isPresent(),"support seed");
                            eq(SHELF,live.state(shelfAt).orElseThrow());eq(new StringTag("minecraft:chiseled_bookshelf"),live.blockEntity(shelfAt).orElseThrow().children().get("id"));
                            var ledger=new PlayerAdvancementLedger(catalog,null);var inventory=new StockPlayInventoryOwner(null,0,()->true);
                            var held=new Stack(StockItemData.id("minecraft:comparator"),1,List.of());inventory.inventory().setMenuSlot(36,held);
                            var motion=StockLocalCommandInputTest.player(new Vec3(at.x()+0.5,80,at.z()+2.5),facing*90,0).motion();
                            var use=new LiveBlockUseIngress(live,hooks.blocks(),inventory,()->motion,()->false,-64,320,
                                    p->true,p->false,b->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,i+1));
                            var rewards=new ArrayList<PlayerAdvancementLedger.Reward>();int[] calls={0};
                            use.onPlaced((pos,state)->{eq(at,pos);calls[0]++;rewards.addAll(ledger.placedAt(pos,state,live,NOW));});
                            if(i==5)use.withPlacement((pos,against,state)->new PreparedCohortService.PlacementDecision(state,true));
                            place(use,support,i+1);
                            if(i==5){eq(0,calls[0]);eq(held,inventory.held());eq(null,ledger.snapshot());eq(0,live.state(at).orElseThrow());continue;}
                            eq(1,calls[0]);eq(null,inventory.held());int comparator=live.state(at).orElseThrow();
                            check(R.commandText(comparator).startsWith("minecraft:comparator[facing="+facings[facing]+","),"physical comparator orientation "+R.commandText(comparator));
                            savedStates.put(at,comparator);savedStates.put(shelfAt,SHELF);
                            if(i==4){eq(List.of(),rewards);eq(null,ledger.snapshot());continue;}
                            eq(List.of(new PlayerAdvancementLedger.Reward(0,List.of())),rewards);
                            UUID player=new UUID(0,i+1);persist(files,ledger,player,nativeGrant.get("comparator"),physical);
                            var cold=new PlayerAdvancementLedger(catalog,files.load(PlayerProgressFiles.Kind.ADVANCEMENTS,player).orElseThrow());
                            eq(List.of(),cold.placedAt(at,live,NOW+1000));eq(List.of(),cold.placedAt(shelfAt,live,NOW+1000));eq(null,cold.snapshot());
                            // Passive inverse criterion proof on the same held physical states.
                            // Player bookshelf placement itself is deliberately not admitted by this patch.
                            var inverse=new PlayerAdvancementLedger(catalog,null);
                            eq(List.of(new PlayerAdvancementLedger.Reward(0,List.of())),inverse.placedAt(shelfAt,live,NOW));
                            persist(files,inverse,new UUID(0,20+i),nativeGrant.get("chiseled_bookshelf"),physical);
                        }
                        var unknown=new BlockPos(200,80,200);var unheld=new PlayerAdvancementLedger(catalog,null);
                        eq(OptionalInt.empty(),live.state(unknown));eq(List.of(),unheld.placedAt(unknown,live,NOW));eq(null,unheld.snapshot());
                        eq(OptionalInt.empty(),live.state(unknown));check(level.full(new ChunkPos(12,12)).isEmpty(),"unheld criterion acquired column");
                        live.flush();
                    }finally{for(var hold:holds)hold.close();}
                }
            }
            // Physical Anvil and claim files survive without loading/generating any unknown cells.
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                for(var e:savedStates.entrySet()){
                    var at=e.getKey();var palette=doc.section(at.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    eq(e.getValue(),palette.get(at.x()&15,at.y()&15,at.z()&15));
                }
            }
            try(var save=SavedWorldStart.open(root)){
                var files=new PlayerProgressFiles(root);
                for(var e:physical.entrySet()){
                    check(Arrays.equals(e.getValue(),Files.readAllBytes(root.resolve("players/advancements/"+e.getKey()+".json"))),"cold native bytes differ");
                    var cold=new PlayerAdvancementLedger(catalog,files.load(PlayerProgressFiles.Kind.ADVANCEMENTS,e.getKey()).orElseThrow());eq(null,cold.snapshot());
                }
            }
            eq(8,physical.size());eq(10,savedStates.size());
            System.out.println("4 actual stock comparator placements, one wrong-facing and one veto, 4 inverse passive held shelf proofs, 8 native-byte physical advancement files, 10 cold Anvil states; bookshelf player placement remains absent");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalog=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),registry);nativeTrace(catalog);
        var grant=new HashMap<String,byte[]>();for(String line:resource("stock-bookshelf-grant-native.tsv").split("\n")){
            var f=line.split("\t");grant.put(f[0],HexFormat.of().parseHex(f[1]));
        }
        eq(2,grant.size());actual(catalog,registry,assets,grant);
    }
}
