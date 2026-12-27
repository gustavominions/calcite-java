package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Actual native non-ceiling check_banners in a staged held raster turn. */
public final class StockRasterBannerCheckOwnerTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final int CENTER=-976;
    private static final byte[] BLANK=new byte[16384];
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag banner(int x,int y,int z,String color,String name){
        var fields=new HashMap<String,Tag>();
        fields.put("pos",new IntArrayTag(new int[]{x,y,z}));
        if(color!=null)fields.put("color",new StringTag(color));
        if(name!=null)fields.put("name",new StringTag(name));
        return new CompoundTag(fields);
    }
    private static final CompoundTag MISS1=banner(16,40,-16,"red","missing one");
    private static final CompoundTag MISS2=banner(16,41,-16,"blue","missing two");
    private static final CompoundTag OLD=banner(18,39,16,"blue","old");
    private static final CompoundTag DYE=banner(19,39,16,"blue","same name");
    private static final CompoundTag KEEP=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{17,39,16}),
            "color",new StringTag("blue"),"name",new ListTag(10,List.of(new CompoundTag(Map.of(
                    "type",new StringTag("text"),"text",new StringTag("keep")))))));
    private static final CompoundTag OUT=banner(-900,40,-900,null,null);
    private static final CompoundTag FRAME=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{-884,40,-884}),
            "rotation",new IntTag(90),"entity_id",new IntTag(23)));
    private static final List<CompoundTag> EXTRA=java.util.stream.IntStream.range(0,5).mapToObj(i->
            banner(-880+i*16,40,-800,null,"unsampled "+i)).toList();
    private static final ListTag ROWS=new ListTag(10,java.util.stream.Stream.concat(
            java.util.stream.Stream.of(MISS1,KEEP,DYE,MISS2,OUT,OLD,banner(16,40,-16,"red","last missing")),
            EXTRA.stream()).map(r->(Tag)r).toList());
    private static final ListTag FRAMES=new ListTag(10,List.of(FRAME));
    private static final List<CompoundTag> WIDE_EXTRA=List.of(
            banner(-800,41,-700,"red","wide extra a"),banner(-784,41,-700,"blue","wide extra b"));
    private static final ListTag WIDE_ROWS=new ListTag(10,java.util.stream.Stream.concat(
            ROWS.elements().stream(),WIDE_EXTRA.stream()).map(r->(Tag)r).toList());
    private static ListTag survivors(){return survivors(false);}
    private static ListTag survivors(boolean wide){
        // Native default 16-bin table, in independent saved index
        // order, not the live raw decoration order.
        var index=wide?new HashMap<String,Tag>(32):new HashMap<String,Tag>();
        index.put("banner-17,39,16",KEEP);index.put("banner--900,40,-900",OUT);
        for(var raw:EXTRA){int[] p=((IntArrayTag)raw.children().get("pos")).value();
            index.put("banner-"+p[0]+","+p[1]+","+p[2],raw);}
        if(wide)for(var raw:WIDE_EXTRA){int[] p=((IntArrayTag)raw.children().get("pos")).value();index.put("banner-"+p[0]+","+p[1]+","+p[2],raw);}

        return new ListTag(10,List.copyOf(index.values()));
    }
    private static StockMapScaling.MapData map(byte[] colors,Tag banners){return map(colors,banners,FRAMES);}
    private static StockMapScaling.MapData map(byte[] colors,Tag banners,Tag frames){
        return new StockMapScaling.MapData(END,CENTER,CENTER,4,true,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(colors),banners,frames,null));
    }
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static CompoundTag entity(int x,int z,Tag name){
        var fields=new HashMap<String,Tag>(Map.of("id",new StringTag("minecraft:banner"),"x",new IntTag(x),
                "y",new IntTag(39),"z",new IntTag(z)));
        if(name!=null)fields.put("CustomName",name);
        return new CompoundTag(fields);
    }
    static void seedBannerChunk(Path root,boolean unsupported)throws IOException{seedBannerChunk(root,END,unsupported);}
    static void seedBannerChunk(Path root,String dimension,boolean unsupported)throws IOException{
        seedBannerChunk(root,dimension,unsupported,null);
    }
    static void seedBannerChunk(Path root,String dimension,boolean unsupported,calcite.game.BlockPos extra)throws IOException{
        var pos=new ChunkPos(1,1);
        var w=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            w.setBlock(x,40,z,state("end_stone"));blocks.set(x,40&15,z,state("end_stone"));
        }
        for(int x=1;x<=3;x++){
            int state=state(x==3?"red_wall_banner":"blue_banner");
            w.setBlock(x,39,0,state);blocks.set(x,39&15,0,state);
        }
        if(extra!=null){
            if(extra.x()>>4!=1||extra.z()>>4!=1||extra.y()!=39)throw new IllegalArgumentException("extra physical banner column");
            int state=state("blue_banner");
            w.setBlock(extra.x()&15,39,extra.z()&15,state);
            blocks.set(extra.x()&15,39&15,extra.z()&15,state);
        }
        var sections=new ArrayList<Tag>();for(int y=-1;y<=16;y++){
            var section=ChunkSectionNbt.create(y).withLight(false,new NibbleLayer(0));
            if(y==(40>>4))section=section.withPalette(blocks.kind(),REG.blockStates(),blocks);sections.add(section.tag());
        }
        var heights=new HashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(w.heightWords(kind)));
        var doc=ChunkNbtDocument.createFull(pos,0);var tags=new HashMap<>(doc.tag().children());
        tags.put("sections",new ListTag(10,sections));tags.put("Heightmaps",new CompoundTag(heights));
        tags.put("isLightOn",new ByteTag((byte)1));
        var entities=new ArrayList<Tag>(List.of(entity(17,16,new CompoundTag(Map.of("text",new StringTag("keep")))),
                entity(18,16,unsupported?new CompoundTag(Map.of("text",new StringTag("old"),"bold",new ByteTag((byte)1))):new StringTag("new")),
                entity(19,16,new StringTag("same name"))));
        if(extra!=null)entities.add(entity(extra.x(),extra.z(),new StringTag("tree alt")));
        tags.put("block_entities",new ListTag(10,entities));
        try(var region=AnvilRegionFile.open(root.resolve("dimensions/"+dimension.replace(':','/')+"/region"),0,0,false)){
            doc.withTag(new CompoundTag(tags)).writeTo(region,AnvilCompression.DEFLATE,2);
        }
    }
    private static StockPlayInventoryOwner inv(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int slot)throws Exception{
        var inv=new PlayerInventory<Stack>();inv.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
        var uuid=new UUID(9914,serial);var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static StockLockedMapDelivery.Pose pose(String name,boolean active){
        return new StockLockedMapDelivery.Pose(name,END,active?80:8000,active?128:8000,0,false,OptionalLong.of(0));
    }
    private static List<String> named(PlayMapPackets.Update update){
        return update.decorations().orElseThrow().stream().filter(m->m.type()>=10).map(m->m.name()
                .map(t->((StringTag)t).value()).orElse("unnamed")).toList();
    }
    private static PlayMapPackets.Update packet(List<byte[]> out)throws IOException{
        if(out.isEmpty())return null;eq(out.size(),1);return PlayMapPackets.decode(out.removeFirst());
    }
    private static void physical(Path root,boolean markerOnly,boolean unsupported,boolean wide)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockEndMapRasterOwnerTest.seedEnd(root);seedBannerChunk(root,unsupported);
        byte[] beforeColors=BLANK.clone();
        if(markerOnly)beforeColors[126+127*128]=9;
        var rawRows=wide?WIDE_ROWS:ROWS;var frameRows=wide?null:FRAMES;
        var initial=map(beforeColors,rawRows,frameRows);
        eq(initial.managedFrameRasterSource(),!wide);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",initial.packedData()))))));
        byte[] before=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        byte[] expected=beforeColors.clone();
        if(!markerOnly&&!unsupported){expected[126+127*128]=9;expected[127+126*128]=9;}
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=world.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            var observations=new ArrayList<String>();
            StockDryMapRaster.Read read=new StockDryMapRaster.Read(){
                public Optional<WorldChunk.DryMapPixel> pixel(String d,int x,int z,int scale){
                    return d.equals(END)?level.stockMapPixel(x,z,scale):Optional.empty();
                }
                public StockDryMapRaster.BannerMatch banner(String d,StockDryMapRaster.Banner b){
                    eq(d,END);var match=level.stockMapBanner(b);observations.add(b.key()+":"+match);return match;
                }
            };
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            var inRange=new java.util.concurrent.atomic.AtomicBoolean(true);
            try(var a=maps.carrier(inv(saved,maps,root,1,0),()->true,()->pose("a",inRange.get()),read);
                var b=maps.carrier(inv(saved,maps,root,2,9),()->true,()->pose("b",false),read)){
                for(int step=1;step<=16;step++){
                    if(step==15)inRange.set(false);
                    a.tick(group->{aOut.addAll(group);return true;});
                    b.tick(group->{bOut.addAll(group);return true;});
                    var pa=packet(aOut);var pb=packet(bOut);
                    if(step==1){
                        var initialNames=new ArrayList<>(List.of("last missing","keep","same name","missing two","unnamed","old"));
                        for(int i=0;i<5;i++)initialNames.add("unsampled "+i);
                        if(wide)initialNames.addAll(List.of("wide extra a","wide extra b"));
                        eq(named(pa),initialNames);
                        eq(named(pb),named(pa));
                    }
                    if(step<14){
                        eq(maps.snapshot(7).contents().banners(),rawRows);
                    }else if(unsupported){
                        eq(pa,null);eq(pb,null);eq(maps.snapshot(7).contents().banners(),rawRows);
                    }else{
                        eq(maps.snapshot(7).contents().banners(),survivors(wide));
                        eq(maps.snapshot(7).contents().bannerIndex().capacity(),wide?32:16);
                        if(step==14){
                            if(markerOnly){eq(pa,null);eq(pb,null);}
                            else{
                                eq(pa.patch(),Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,9,9,0})));
                                eq(pb.patch(),pa.patch());eq(pa.decorations(),Optional.empty());eq(pb.decorations(),Optional.empty());
                            }
                        }else if(step==16){
                            var remaining=new ArrayList<>(List.of("keep","unnamed"));
                            for(int i=0;i<5;i++)remaining.add("unsampled "+i);
                            if(wide)remaining.addAll(List.of("wide extra a","wide extra b"));
                            eq(named(pa),remaining);eq(named(pb),named(pa));
                            eq(pa.patch(),Optional.empty());eq(pb.patch(),Optional.empty());
                        }else{eq(pa,null);eq(pb,null);}
                    }
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            // Native scans x then z, and matching same-x/z rows in
            // HashMap order even outside the actual drawable radius.
            eq(observations.size(),unsupported?4:5);
            var keys=observations.stream().map(s->s.substring(0,s.indexOf(':'))).toList();
            var sameColumn=wide?new HashMap<String,Tag>(32):new HashMap<String,Tag>();sameColumn.put("banner-16,40,-16",MISS1);sameColumn.put("banner-16,41,-16",MISS2);
            var expectedKeys=new ArrayList<>(sameColumn.keySet());
            expectedKeys.add("banner-17,39,16");expectedKeys.add("banner-18,39,16");
            if(!unsupported)expectedKeys.add("banner-19,39,16");
            eq(keys,expectedKeys);
            eq(observations.get(2),"banner-17,39,16:SAME");
            eq(observations.get(3),"banner-18,39,16:"+(unsupported?"UNKNOWN":"GONE"));
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
            saved.rescueTick(14);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),unsupported);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var cold=saved.stockMapScaling().snapshot(7);
            eq(cold.contents().banners(),unsupported?rawRows:survivors(wide));eq(cold.contents().frames(),frameRows);
            if(wide&&!unsupported)eq(cold.contents().bannerIndex().capacity(),16);
            eq(Arrays.equals(cold.contents().colors().value(),expected),true);
        }
    }
    private static ListTag earlyRows(){
        // Nine keys in the exact same low-64 bin of an actual
        // sampled source pixel. A native cold load triggers 16→32
        // while retaining the nine-key *list* chain.
        String first="banner-16,40,0";int h=first.hashCode();int bin=(h^(h>>>16))&63;
        var rows=new ArrayList<Tag>();
        outer:for(int x=16;x<32;x++)for(int z=0;z<32;z++)for(int y=38;y<=41;y++){
            String key="banner-"+x+","+y+","+z;int k=key.hashCode();
            if(((k^(k>>>16))&63)==bin)rows.add(banner(x,y,z,"red","early "+rows.size()));
            if(rows.size()==9)break outer;
        }
        eq(rows.size(),9);return new ListTag(10,rows);
    }
    private static void physicalEarly(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockEndMapRasterOwnerTest.seedEnd(root);
        var raw=earlyRows();var initial=map(BLANK,raw,null);
        eq(initial.contents().bannerIndex().capacity(),32);
        eq(initial.dryRasterSource(),true);eq(initial.managedFrameRasterSource(),false);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",initial.packedData()))))));
        byte[] before=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        var expected=BLANK.clone();expected[126+127*128]=9;expected[127+126*128]=9;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=world.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            var observed=new ArrayList<String>();
            StockDryMapRaster.Read read=new StockDryMapRaster.Read(){
                public Optional<WorldChunk.DryMapPixel> pixel(String d,int x,int z,int scale){
                    return d.equals(END)?level.stockMapPixel(x,z,scale):Optional.empty();
                }
                public StockDryMapRaster.BannerMatch banner(String d,StockDryMapRaster.Banner b){
                    eq(d,END);var match=level.stockMapBanner(b);eq(match,StockDryMapRaster.BannerMatch.GONE);
                    observed.add(b.key());return match;
                }
            };
            var inRange=new java.util.concurrent.atomic.AtomicBoolean(true);
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            try(var a=maps.carrier(inv(saved,maps,root,1,0),()->true,()->pose("a",inRange.get()),read);
                var b=maps.carrier(inv(saved,maps,root,2,9),()->true,()->pose("b",false),read)){
                for(int step=1;step<=16;step++){
                    if(step==15)inRange.set(false);
                    a.tick(group->{aOut.addAll(group);return true;});
                    b.tick(group->{bOut.addAll(group);return true;});
                    var pa=packet(aOut);var pb=packet(bOut);
                    if(step==1){
                        var names=java.util.stream.IntStream.range(0,9).mapToObj(i->"early "+i).toList();
                        eq(named(pa),names);eq(named(pb),names);
                    }
                    if(step<14)eq(maps.snapshot(7).contents().banners(),raw);
                    else{
                        eq(maps.snapshot(7).contents().banners(),null);
                        eq(maps.snapshot(7).contents().bannerIndex().capacity(),32);
                        if(step==14){
                            eq(pa.patch(),Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,9,9,0})));
                            eq(pb.patch(),pa.patch());eq(pa.decorations(),Optional.empty());eq(pb.decorations(),Optional.empty());
                        }else if(step==16){
                            eq(named(pa),List.of());eq(named(pb),List.of());
                            eq(pa.patch(),Optional.empty());eq(pb.patch(),Optional.empty());
                        }
                    }
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
            }
            eq(observed,initial.rasterBanners().stream().sorted(Comparator
                    .comparingInt((StockDryMapRaster.Banner b)->b.x()>>4)
                    .thenComparingInt(b->b.z()>>4)
                    .thenComparingInt(StockDryMapRaster.Banner::x)
                    .thenComparingInt(StockDryMapRaster.Banner::z))
                    .map(StockDryMapRaster.Banner::key).toList());
            eq(observed.size(),9);eq(Set.copyOf(level.fullDemand()),demand);
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
            saved.rescueTick(14);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),false);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var cold=saved.stockMapScaling().snapshot(7);
            eq(cold.contents().banners(),null);eq(cold.contents().bannerIndex().capacity(),0);
            eq(Arrays.equals(cold.contents().colors().value(),expected),true);
        }
    }
    private static void physicalTree(Path root,boolean keepTree,boolean unknown,boolean noGuard)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockEndMapRasterOwnerTest.seedEnd(root);
        var fixture=StockBannerTreeIndexTest.rasterFixture(keepTree);
        var raw=fixture.raw();
        if(unknown){
            // A saved anchor outside the actual held End's legal Y
            // range is unknown, not evidence of a missing banner.
            var rows=new ArrayList<>(raw.elements());
            rows.add(banner(16,300,-14,"red","unknown third column"));
            raw=new ListTag(10,rows);
        }
        var initial=map(BLANK,raw,null);
        eq(initial.dryRasterSource(),true);eq(initial.managedFrameRasterSource(),false);
        eq(initial.contents().bannerIndex().listOnly(),false);
        var expected=BLANK.clone();
        if(!unknown&&!noGuard){expected[126+127*128]=9;expected[127+126*128]=9;}
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",initial.packedData()))))));
        byte[] before=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=world.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            var observed=new ArrayList<String>();var pixels=new ArrayList<String>();
            StockDryMapRaster.Read read=new StockDryMapRaster.Read(){
                public boolean bannerChecks(){return true;}
                public Optional<WorldChunk.DryMapPixel> pixel(String d,int x,int z,int scale){
                    pixels.add(x+","+z);return d.equals(END)?level.stockMapPixel(x,z,scale):Optional.empty();
                }
                public StockDryMapRaster.BannerMatch banner(String d,StockDryMapRaster.Banner b){
                    eq(d,END);var match=level.stockMapBanner(b);
                    observed.add(b.key()+":"+match);return match;
                }
            };
            var aInv=inv(saved,maps,root,1,0);var bInv=inv(saved,maps,root,2,9);
            var inRange=new java.util.concurrent.atomic.AtomicBoolean(true);
            java.util.function.Supplier<StockLockedMapDelivery.Pose> aPose=()->pose("a",inRange.get());
            var bPose=pose("b",false);
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            var rawNames=raw.elements().stream().map(row->((StringTag)((CompoundTag)row).children().get("name")).value()).toList();
            var liveNames=rawNames.stream().filter(n->n.startsWith("survivor ")).toList();
            // An actual existing ordinary holder + guard. No new
            // holder or terrain acquisition is created by the tree.
            try(var a=maps.carrier(aInv,()->true,aPose,read);
                var b=maps.carrier(bInv,()->true,()->bPose,read);
                var ga=noGuard?null:maps.observeFrameDraw(aInv,()->true,aPose);
                var gb=maps.observeFrameDraw(bInv,()->true,()->bPose)){
                for(int step=1;step<=16;step++){
                    if(step==15)inRange.set(false);
                    a.tick(g->{aOut.addAll(g);return true;});b.tick(g->{bOut.addAll(g);return true;});
                    var pa=packet(aOut);var pb=packet(bOut);
                    if(step==1&&!noGuard){eq(named(pa),rawNames);eq(named(pb),rawNames);}
                    if(noGuard){eq(pa,null);eq(pb,null);}
                    if(step<14||unknown||noGuard){
                        eq(maps.snapshot(7),initial);
                        if(step>=14){eq(pa,null);eq(pb,null);}
                    }else{
                        eq(maps.snapshot(7).contents().bannerIndex(),fixture.after());
                        eq(maps.snapshot(7).contents().banners(),fixture.after().pack());
                        if(step==14){
                            eq(pa.patch(),Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,9,9,0})));
                            eq(pb.patch(),pa.patch());eq(pa.decorations(),Optional.empty());eq(pb.decorations(),Optional.empty());
                        }else if(step==16){
                            eq(named(pa),liveNames);eq(named(pb),liveNames);
                            eq(pa.patch(),Optional.empty());eq(pb.patch(),Optional.empty());
                        }else{eq(pa,null);eq(pb,null);}
                    }
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            if(noGuard){eq(observed,List.of());eq(pixels,List.of());}
            else if(unknown){
                eq(observed.getLast(),"banner-16,300,-14:UNKNOWN");
                // At least the preceding two X/Z groups were
                // physically checked before the refused third group.
                eq(observed.stream().filter(o->o.endsWith(":GONE")).count()>=9,true);
            }else{
                eq(observed,fixture.checked().stream().map(k->k+":GONE").toList());
                var afterMap=maps.snapshot(7);
                eq(initial.validDryRasterReplacement(afterMap,fixture.checked()),true);
                eq(initial.withDryRaster(expected,Set.copyOf(fixture.checked())),null);
                eq(initial.validDryRasterReplacement(afterMap,Set.copyOf(fixture.checked())),false);
                if(keepTree){
                    var reversed=new ArrayList<>(fixture.checked());Collections.reverse(reversed);
                    eq(initial.validDryRasterReplacement(afterMap,reversed),false);
                }
                var duplicate=new ArrayList<>(fixture.checked());duplicate.add(duplicate.getFirst());
                eq(initial.withDryRaster(expected,duplicate),null);
            }
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
            saved.rescueTick(14);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),unknown||noGuard);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var cold=saved.stockMapScaling().snapshot(7);
            eq(cold.contents().banners(),unknown||noGuard?raw:fixture.after().pack());
            eq(cold.contents().bannerIndex(),StockBannerIndex.read(cold.contents().banners()));
            eq(Arrays.equals(cold.contents().colors().value(),expected),true);
        }
    }
    public static void main(String[] args)throws Exception{
        var m=map(BLANK,ROWS);
        eq(m.dryRasterSource(),true);
        eq(m.validDryRasterReplacement(m.withDryRaster(BLANK,Set.of("banner-16,40,-16")),
                Set.of("banner-16,40,-16")),true);
        eq(m.withDryRaster(BLANK,Set.of("banner-fake")),null);
        var all=new HashSet<String>();for(var banner:m.rasterBanners())all.add(banner.key());
        var empty=m.withDryRaster(BLANK,all);eq(empty.contents().banners(),null);
        eq(m.validDryRasterReplacement(empty,all),true);
        eq(m.validDryRasterReplacement(empty),false);
        var root=Files.createTempDirectory("stock-map-banner-check");
        try{
            physical(root.resolve("combined"),false,false,false);
            physical(root.resolve("markers-only"),true,false,false);
            physical(root.resolve("unknown"),false,true,false);
            physical(root.resolve("wide-retained"),false,false,true);
            physicalEarly(root.resolve("early-collision"));
            physicalTree(root.resolve("tree-retained"),true,false,false);
            physicalTree(root.resolve("tree-untreeified"),false,false,false);
            physicalTree(root.resolve("tree-unknown"),true,true,false);
            physicalTree(root.resolve("tree-no-guard"),true,false,true);
            System.out.println("native held End check_banners: duplicate and same-x/z index, out-of-radius missing rows, same literal retained, changed name/dye removed, marker-only and combined dirty cuts, ambiguity atomic refusal, nine-long early-split list removal and retained 32/cold0, exact checkpoint/cold rescue; dynamic native tree root-to-front checks (26 gone keys in six groups), retained and untreeified, unknown and absent-guard atomic refusal");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
