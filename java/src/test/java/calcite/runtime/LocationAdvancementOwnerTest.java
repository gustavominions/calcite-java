package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.game.ChunkTickets.*;
import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class LocationAdvancementOwnerTest {
    private static final ChunkPos WING=new ChunkPos(0,0),START=new ChunkPos(6,0);
    private static final String FORT="minecraft:fortress",DESERT="minecraft:desert",PLAINS="minecraft:plains";
    private static final String POWDER="minecraft:powder_snow";
    private static final Vec3 INSIDE=new Vec3(4.5,64.5,4.5),GAP=new Vec3(9.5,64.5,4.5);
    private static Map<?,?> condition(Map<String,?> place){
        return Map.of("player",Map.of("type","minecraft:entity_properties","entity","this","predicate",Map.of("minecraft:location",place)));
    }
    private static StockAdvancementCatalog.Definition def(String name,Map<?,?> condition,int reward) {
        return new StockAdvancementCatalog.Definition("test:"+name,
                List.of(new StockAdvancementCatalog.Criterion("here","minecraft:location",condition)),
                List.of(List.of("here")),reward,List.of());
    }
    private static StockAdvancementCatalog catalog(StockAdvancementCatalog.Definition... rows) {
        var map=new LinkedHashMap<String,StockAdvancementCatalog.Definition>();
        for(var row:rows)map.put(row.id(),row);
        return new StockAdvancementCatalog(map,Map.of());
    }
    private static List<Integer> xp(List<PlayerAdvancementLedger.Reward> rewards){return rewards.stream().map(PlayerAdvancementLedger.Reward::experience).toList();}
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static PlayerAdvancementLedger reload(StockAdvancementCatalog catalog,byte[] saved)throws Exception{
        Object data=JsonReader.parseTree(new String(saved,StandardCharsets.UTF_8));
        return new PlayerAdvancementLedger(catalog,new HistoricalPlayerProgress.Loaded(data,MinecraftProtocol.DATA_VERSION,
                HistoricalPlayerProgress.Fallback.NONE));
    }
    private static final class Reads implements PlayerAdvancementLedger.LocationWorld {
        final TicketedStockLevel level;
        final List<String> order=new ArrayList<>();
        Reads(TicketedStockLevel level){this.level=level;}
        public Optional<String> biome(BlockPos at){order.add("biome");return level.biome(at);}
        public List<String> references(BlockPos at){order.add("refs");return level.structureReferences(at);}
        public boolean piece(BlockPos at,String id){order.add(id);return level.structureContains(at,id,true,0);}
    }
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("location-advancement-owner");
        try{
            SavedWorldStartTest.setUp(root);
            var region=root.resolve("dimensions/fixture/deep/region");
            var start=new CompoundTag(Map.of("id",new StringTag(FORT),"ChunkX",new IntTag(6),"ChunkZ",new IntTag(0),
                    "references",new IntTag(0),"Children",new ListTag(10,List.of(piece(0,7),piece(12,15)))));
            var starts=new CompoundTag(Map.of("starts",new CompoundTag(Map.of(FORT,start))));
            var references=new CompoundTag(Map.of("References",new CompoundTag(Map.of(FORT,new LongArrayTag(new long[]{START.pack()})))));
            var registries=VanillaWorldRegistries.v26_4_1();
            var biomes=registries.biomes();
            var palette=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomes.size(),biomes.decode(new StringTag(PLAINS)));
            palette.set(4,0,4,biomes.decode(new StringTag(DESERT)));
            var blockNames=registries.blockStates();
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockNames.size(),blockNames.decode(new StringTag("minecraft:air")));
            blocks.set(4,0,4,blockNames.decode(new StringTag(POWDER)));
            var wing=ChunkNbtDocument.createFull(WING,0).withSection(ChunkSectionNbt.create(4)
                    .withPalette(RuntimePalette.Kind.BIOMES,biomes,palette)
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,blockNames,blocks));
            wing=withFields(wing,Map.of("structures",references,"isLightOn",new ByteTag((byte)1)));
            var proto=withFields(ChunkNbtDocument.createFull(START,0),
                    Map.of("status",new StringTag("minecraft:structure_starts"),"structures",starts));
            try(var file=AnvilRegionFile.open(region,0,0,false)){
                wing.writeTo(file,AnvilCompression.DEFLATE,77);proto.writeTo(file,AnvilCompression.DEFLATE,77);
            }
            var names=new SavedChunkTicks.Names(){public int id(String s){throw new AssertionError(s);}public String name(int i){throw new AssertionError(i);}};
            var ticks=new SavedChunkTicks(names,names);
            try(var world=SavedWorldStart.open(root);var stream=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var settings=(CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var storage=world.openStockChunkStorage("fixture:deep",(CompoundTag)settings.children().get("data"),ticks,FreshStockLighting::project);
                var pool=Executors.newSingleThreadExecutor();
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation "+p);},
                        pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(WING,new Ticket(Type.PREGEN,33))));
                    level.startWork(WING,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(WING,false);
                    check(level.available(WING)&&!level.available(START),"only reference column held");
                    var filePath=region.resolve(WING.regionFilename());byte[] before=Files.readAllBytes(filePath);
                    eq(level.biome(new BlockPos(4,64,4)),Optional.of(DESERT));
                    eq(level.biome(new BlockPos(5,64,4)),Optional.of(PLAINS));
                    eq(level.biome(new BlockPos(9,64,4)),Optional.of(PLAINS));
                    check(level.structureContains(new BlockPos(4,64,4),FORT,true,0),"inside piece");
                    check(level.structureContains(new BlockPos(9,64,4),FORT,false,0),"whole start gap");
                    check(!level.structureContains(new BlockPos(9,64,4),FORT,true,0),"gap isn't a piece");

                    nativeStatusOrder(level);
                    var unsupported=def("unsupported",condition(Map.of("biomes",DESERT,"light",Map.of())),99);
                    var wrong=def("wrong",condition(Map.of("dimension","minecraft:overworld","biomes",DESERT)),99);
                    var tag=def("unbound_tag",condition(Map.of("biomes","#minecraft:is_badlands")),99);
                    var finished=new StockAdvancementCatalog.Definition("test:alternative",List.of(
                            new StockAdvancementCatalog.Criterion("done","minecraft:tick",Map.of()),
                            new StockAdvancementCatalog.Criterion("location","minecraft:location",condition(Map.of("structures",FORT)))),
                            List.of(List.of("done","location")),17,List.of());
                    var cat=catalog(def("fortress",condition(Map.of("structures",FORT)),5),
                            def("desert",condition(Map.of("biomes",DESERT)),7),
                            def("both",condition(Map.of("dimension","fixture:deep","biomes",List.of(DESERT,PLAINS),
                                    "structures",List.of(FORT),"position",Map.of("x",Map.of("min",new JsonReader.NumberToken("4"),"max",new JsonReader.NumberToken("5"))))),11),
                            def("plains",condition(Map.of("biomes",PLAINS)),13),finished,unsupported,wrong,tag);
                    var owner=new PlayerAdvancementLedger(cat,null);
                    eq(xp(owner.tick(1)),List.of(17)); // alternative already complete through another trigger.
                    var reader=new Reads(level);
                    eq(xp(owner.location(19,"fixture:deep",INSIDE,reader,2)),List.of());eq(reader.order,List.of());
                    eq(xp(owner.location(20,"fixture:deep",INSIDE,reader,3)),List.of(11,7,5));
                    eq(reader.order,List.of("biome","refs",FORT));
                    reader.order.clear();
                    byte[] saved=Objects.requireNonNull(owner.snapshot());
                    var restarted=reload(cat,saved);
                    eq(xp(restarted.location(40,"fixture:deep",INSIDE,reader,4)),List.of());
                    eq(reader.order,List.of("biome"));check(restarted.snapshot()==null,"no duplicate claims");
                    reader.order.clear();
                    eq(xp(restarted.location(60,"fixture:deep",GAP,reader,5)),List.of(13));eq(reader.order,List.of("biome"));
                    reader.order.clear();
                    eq(xp(restarted.location(80,"fixture:deep",INSIDE,reader,6)),List.of());
                    eq(reader.order,List.of()); // all supported, listened location criteria muted.
                    var gap=new PlayerAdvancementLedger(catalog(def("gap",condition(Map.of("structures",FORT)),7)),null);
                    eq(xp(gap.location(20,"fixture:deep",GAP,level,7)),List.of());
                    eq(xp(gap.location(40,"fixture:deep",new Vec3(200,64,200),level,8)),List.of());
                    eq(xp(gap.location(60,"fixture:deep",INSIDE,level,9)),List.of(7));
                    // The final stock LOCATION criterion: actual worn boots and supporting block.
                    // Neither the feet position alone nor the .2F legacy landing lookup suffices.
                    var boots=new Stack(StockItemData.id("minecraft:leather_boots"),1,List.of());
                    var iron=new Stack(StockItemData.id("minecraft:iron_boots"),1,List.of());
                    var inventory=new PlayerInventory<Stack>();
                    var powderCatalog=catalog(def("powder",powderCondition(),19));
                    var bootOwner=new PlayerAdvancementLedger(powderCatalog,null);
                    var above=new Vec3(5.05,65,4.5);var supported=new BlockPos(4,64,4);
                    inventory.setWorn(PlayerInventory.Equipment.HEAD,boots);
                    inventory.setWorn(PlayerInventory.Equipment.FEET,iron);
                    eq(xp(bootOwner.location(20,"fixture:deep",physics(above,true,supported),inventory,level,10)),List.of());
                    inventory.setWorn(PlayerInventory.Equipment.FEET,boots);
                    eq(xp(bootOwner.location(40,"fixture:deep",physics(above,false,supported),inventory,level,11)),List.of());
                    // Grounded but the actual support is not powder; a feet-coordinate match cannot grant.
                    eq(xp(bootOwner.location(60,"fixture:deep",physics(INSIDE,true,new BlockPos(5,64,4)),inventory,level,12)),List.of());
                    eq(xp(bootOwner.location(79,"fixture:deep",physics(above,true,supported),inventory,level,13)),List.of());
                    eq(xp(bootOwner.location(80,"fixture:deep",physics(above,true,supported),inventory,level,14)),List.of(19));
                    eq(xp(reload(powderCatalog,bootOwner.snapshot()).location(100,"fixture:deep",physics(above,true,supported),inventory,level,15)),List.of());
                    // No remembered support: native falls back to floor(y - 1e-5F), not floor(y - .2F).
                    var fallback=new PlayerAdvancementLedger(powderCatalog,null);
                    eq(xp(fallback.location(20,"fixture:deep",physics(new Vec3(4.5,64.05,4.5),true,null),inventory,level,16)),List.of(19));
                    var unloaded=new PlayerAdvancementLedger(powderCatalog,null);
                    eq(xp(unloaded.location(20,"fixture:deep",physics(new Vec3(200,64.05,200),true,null),inventory,level,17)),List.of());
                    check(level.full(START).isEmpty()&&level.editable(START).isEmpty()&&Arrays.equals(before,Files.readAllBytes(filePath)),
                            "location queries did not promote or rewrite the unheld start");
                }finally{pool.shutdownNow();}
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        coldRewardOrder();
        int[] stock=stockConditions();
        System.out.println("location advancements actual held biome/structure-piece/equipment/stepping-on and saved claims, 20 tick cadence, no reread of completed rows; stock conditions "+stock[0]+"/"+stock[1]);
    }
    /** Source witness: src/test/cal_3051.calx (seven specific biome criteria,
     * five structures, then only high/low general position predicates). */
    private static void nativeStatusOrder(TicketedStockLevel level)throws Exception{
        String jar=System.getenv("CALCITE_TEST_SERVER_JAR"),registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(jar==null||registry==null)return;
        var stock=StockAdvancementCatalog.load(Path.of(jar),calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var defs=new TreeMap<String,StockAdvancementCatalog.Definition>();
        for(var row:stock.triggeredBy("minecraft:location"))defs.put(row.definition().id(),row.definition());
        for(String name:List.of("high","low")){
            var query=condition(Map.of("structures","minecraft:trial_chambers","position",Map.of("y",Map.of(
                    name.equals("high")?"min":"max",new JsonReader.NumberToken("200")))));
            String id="test:"+name;defs.put(id,new StockAdvancementCatalog.Definition(id,List.of(
                    new StockAdvancementCatalog.Criterion("in","minecraft:location",query)),List.of(List.of("in")),0,List.of()));
        }
        var cat=new StockAdvancementCatalog(defs,Map.of());eq(cat.triggeredBy("minecraft:location").size(),70);
        var claims=new LinkedHashMap<String,Set<String>>();
        claims.put("test:high",Set.of("in"));claims.put("test:low",Set.of("in"));
        sweep(level,cat,claims,List.of(1,2));
        claims.put("minecraft:adventure/adventuring_time",new LinkedHashSet<>(List.of("minecraft:ice_caves",
                "minecraft:ocean","minecraft:snowy_taiga","minecraft:sulfur_caves","minecraft:windswept_savanna",
                "minecraft:warm_ocean","minecraft:grove")));
        sweep(level,cat,claims,List.of(2,1));
        String[][] places={{"adventure/minecraft_trials_edition","minecraft_trials_edition"},{"nether/find_fortress","fortress"},
                {"story/follow_ender_eye","in_stronghold"},{"nether/find_bastion","bastion"},{"end/find_end_city","in_city"}};
        for(var pair:places)claims.put("minecraft:"+pair[0],Set.of(pair[1]));
        sweep(level,cat,claims,List.of(1));
        claims.remove("test:high");sweep(level,cat,claims,List.of(1)); // position fails before structure read
        claims.remove("test:low");sweep(level,cat,claims,List.of(1,2));
        // CAL-525: can have both pending ranks for exactly the same current FULL holder.
        level.clearResidentReadSlots();level.ageTickets(true);level.ageTickets(true);
        var full=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        full.load(new BlockPos(4,64,4));check(level.acceptResidentReads(full),"missing FULL owner");
        eq(level.locationReferences(new BlockPos(4,64,4)),List.of(FORT));
        level.settleBetweenTicks();check(level.hasReadTicket(WING,33)&&level.hasReadTicket(WING,36),"separate UNKNOWN ranks");
        level.clearResidentReadSlots();
        eq(level.locationBiome(new BlockPos(4,-1,4)),Optional.empty());eq(level.locationReferences(new BlockPos(4,256,4)),List.of());
        eq(level.locationReferences(new BlockPos(200,64,4)),List.of());eq(level.residentReadStatusSlots(),List.of());
        check(!level.hasReadTicket(new ChunkPos(12,0),36),"unheld location minted ticket");
        System.out.println("CAL-3051: 70 criteria, 5 cold masks, native ordered held BIOMES/STRUCTURES, independent UNKNOWN 33/36");
    }
    private static void sweep(TicketedStockLevel level,StockAdvancementCatalog cat,Map<String,Set<String>> claims,List<Integer> expected)throws Exception{
        var saved=new LinkedHashMap<String,Object>();for(var e:claims.entrySet()){
            var names=new LinkedHashMap<String,String>();for(String k:e.getValue())names.put(k,"2026-01-01 00:00:00 +0000");
            saved.put(e.getKey(),Map.of("criteria",names));
        }
        var ledger=reload(cat,calcite.data.ProgressJson.advancements(saved,MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT));
        level.ageTickets(true);level.ageTickets(true);level.clearResidentReadSlots();
        check(!level.hasReadTicket(WING,36),"previous read survived two age passes");
        ledger.location(19,"fixture:deep",GAP,level,501);eq(level.residentReadStatusSlots(),List.of());
        ledger.location(20,"fixture:deep",GAP,level,502);
        var order=level.residentReadStatusSlots().reversed().stream().filter(s->s.key()==WING.pack()).map(s->(int)s.status()).toList();
        eq(order,expected);level.settleBetweenTicks();eq(level.hasReadTicket(WING,36),expected.contains(2));
    }
    private static void coldRewardOrder()throws Exception{
        var defs=new LinkedHashMap<String,StockAdvancementCatalog.Definition>();
        var old=new LinkedHashMap<String,Object>();
        for(int i=0;i<26;i++){
            var d=def("cold_"+i,Map.of(),i);defs.put(d.id(),d);
            if(i>=6)old.put(d.id(),Map.of("criteria",Map.of("here","2026-01-01 00:00:00 +0000")));
        }
        var c=new StockAdvancementCatalog(defs,Map.of());
        var smaller=reload(c,calcite.data.ProgressJson.advancements(old,MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT));
        var world=new PlayerAdvancementLedger.LocationWorld(){
            public Optional<String> biome(BlockPos p){throw new AssertionError("no biome requested");}
            public List<String> references(BlockPos p){throw new AssertionError("no structure requested");}
            public boolean piece(BlockPos p,String key){throw new AssertionError();}
        };
        // Independently calculated from the native 64-slot default and 16-slot loaded tables.
        eq(xp(smaller.location(20,"fixture:deep",INSIDE,world,100)),List.of(2,3,4,5,0,1));
        var fresh=new PlayerAdvancementLedger(c,null);
        eq(xp(fresh.location(20,"fixture:deep",INSIDE,world,101)).stream().filter(i->i<6).toList(),List.of(3,5,1,2,4,0));
        eq(xp(reload(c,smaller.snapshot()).location(40,"fixture:deep",INSIDE,world,102)),List.of());
    }
    private static AuthoritativeMovement.Physics physics(Vec3 at,boolean ground,BlockPos support){
        return new AuthoritativeMovement.Physics(at,new Vec3(0,0,0),ground,false,false,ground,support,false);
    }
    private static Map<?,?> powderCondition(){
        return Map.of("player",Map.of("type","minecraft:entity_properties","entity","this","predicate",
                Map.of("minecraft:equipment",Map.of("feet",Map.of("items","minecraft:leather_boots")),
                        "minecraft:stepping_on",Map.of("block",Map.of("blocks",POWDER)))));
    }
    private static CompoundTag piece(int minX,int maxX){
        return new CompoundTag(Map.of("id",new StringTag("NeBCr"),"BB",new IntArrayTag(new int[]{minX,60,0,maxX,70,7}),
                "O",new IntTag(0),"GD",new IntTag(0)));
    }
    private static ChunkNbtDocument withFields(ChunkNbtDocument doc,Map<String,Tag> fields) {
        var tags=new LinkedHashMap<>(doc.tag().children());tags.putAll(fields);return doc.withTag(new CompoundTag(tags));
    }
    // Optional actual pinned data: test all stock LOCATION criteria against a world holding exactly the
    // condition's requested biome/piece. The held-column exercise above is independent of this optional file.
    private static int[] stockConditions()throws Exception {
        String asset=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(asset==null)return new int[]{0,0};
        var file=Path.of(asset);
        try(var in=Files.newInputStream(file)){
            var digest=MessageDigest.getInstance("SHA-256");
            try(var content=new java.security.DigestInputStream(in,digest)){content.transferTo(OutputStream.nullOutputStream());}
            eq(HexFormat.of().formatHex(digest.digest()),"ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96");
        }
        byte[] bytes;
        try(var outer=new ZipFile(file.toFile());var in=outer.getInputStream(outer.getEntry("META-INF/versions/26.4.1/server-26.4.1.jar"))){
            bytes=in.readNBytes((32<<20)+1);check(bytes.length<=32<<20,"stock inner server limit");
        }
        int supported=0,total=0;
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String path=e.getName();
                if(!path.startsWith("data/minecraft/advancement/")||!path.endsWith(".json"))continue;
                var json=(Map<?,?>)JsonReader.parseTree(new String(zip.readNBytes(1<<20),StandardCharsets.UTF_8));
                for(Object raw:((Map<?,?>)json.get("criteria")).values()){
                    var criterion=(Map<?,?>)raw;
                    if(!"minecraft:location".equals(criterion.get("trigger")))continue;
                    total++;
                    var conditions=(Map<?,?>)criterion.get("conditions");
                    var player=(Map<?,?>)conditions.get("player");var predicates=(Map<?,?>)player.get("predicate");
                    Object found=predicates.get("minecraft:location");
                    String biome=null,structure=null;
                    if(found instanceof Map<?,?> place){
                        biome=(String)place.get("biomes");structure=(String)place.get("structures");
                    }
                    String b=biome,s=structure;
                    boolean powder=predicates.containsKey("minecraft:stepping_on")&&predicates.containsKey("minecraft:equipment");
                    if(powder)eq(conditions,powderCondition());
                    var owner=new PlayerAdvancementLedger(catalog(def("stock",conditions,1)),null);
                    var view=new PlayerAdvancementLedger.LocationWorld(){
                        public Optional<String> biome(BlockPos p){return Optional.ofNullable(b);}
                        public List<String> references(BlockPos p){return s==null?List.of():List.of(s);}
                        public boolean piece(BlockPos p,String id){return id.equals(s);}
                        public Stack wornFeet(){return powder?new Stack(StockItemData.id("minecraft:leather_boots"),1,List.of()):null;}
                        public Optional<String> steppingOn(){return powder?Optional.of(POWDER):Optional.empty();}
                    };
                    boolean awarded=!owner.location(20,"minecraft:overworld",INSIDE,view,10).isEmpty();
                    eq(awarded,b!=null||s!=null||powder);
                    if(awarded)supported++;
                }
            }
        }
        eq(total,68);eq(supported,68);
        return new int[]{supported,total};
    }
}
