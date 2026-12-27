package calcite.runtime;

import calcite.game.BlockPos;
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
import java.util.concurrent.atomic.AtomicInteger;

/** Canonical saved banner index coexisting with actual fixed tracked frames. */
public final class StockTrackingBannerFixedFramesTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(2,64,3),B=new BlockPos(3,64,3);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag banner(int x,int z,String color,Tag name){
        var data=new LinkedHashMap<String,Tag>();
        data.put("pos",new IntArrayTag(new int[]{x,64,z}));
        if(color!=null)data.put("color",new StringTag(color));if(name!=null)data.put("name",name);
        return new CompoundTag(data);
    }
    /* Raw order differs from hash order. A and C share bucket 1.
       One banner shares the actual frame's position; another is off-map. */
    private static final CompoundTag BLUE=banner(5,9,"blue",new StringTag("blue")),
            WHITE=banner(2,3,null,new StringTag("at frame")),ORANGE=banner(9,10,"orange",new StringTag("café 東京")),
            FAR=banner(800,800,"red",new StringTag("outside")),GRAY=banner(1,1,"gray",null);
    private static final ListTag RAW=new ListTag(10,List.of(BLUE,WHITE,ORANGE,FAR,GRAY));
    private static final ListTag PACKED=new ListTag(10,List.of(WHITE,ORANGE,GRAY,FAR,BLUE));
    private static Tag tag(String value){
        var parsed=CommandSnbtPrefix.read(value,0).orElseThrow();
        eq(parsed.translation(),null);eq(parsed.end(),value.length());return parsed.value();
    }
    // These passive forms already have native direct map label fixtures.
    // The persistent banner rows retain their exact original raw NBT.
    private static final CompoundTag R_BLUE=banner(5,9,"blue",tag("{text:'Blue 🌊',color:'#a0b1c2',bold:1b,extra:[{text:'A',color:'gold'},'] ']}")),
            R_WHITE=banner(2,3,null,tag("{text:'plain',type:'text'}")),
            R_ORANGE=banner(9,10,"orange",tag("{translate:'item.minecraft.filled_map',with:[{keybind:'key.jump',font:'uniform',shadow_color:5b}],font:'alt',shadow_color:[0d,1d,0.5d,0.25d],extra:[{text:'A',font:'uniform',shadow_color:3s}]}")),
            R_FAR=banner(800,800,"red",tag("{text:'outside',italic:1b}")),
            R_GRAY=banner(1,1,"gray",tag("[' ~',{text:'★',underlined:1b,italic:0b}]"));
    private static final ListTag RICH_RAW=new ListTag(10,List.of(R_BLUE,R_WHITE,R_ORANGE,R_FAR,R_GRAY));
    private static final ListTag RICH_PACKED=new ListTag(10,List.of(R_WHITE,R_ORANGE,R_GRAY,R_FAR,R_BLUE));
    private static CompoundTag frameRow(BlockPos at,int entity,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}),
                "entity_id",new IntTag(entity),"rotation",new IntTag(rotation)));
    }
    private static StockMapScaling.MapData data(boolean locked,Tag banners,Tag frames){
        return new StockMapScaling.MapData(OVER,0,0,1,true,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),banners,frames,null));
    }
    private static void file(Path path,StockMapScaling.MapData source)throws IOException{
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
    }
    private static CompoundTag physical(BlockPos a,int facing){
        return new CompoundTag(Map.of(
                "id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(1890,a.x())),
                "Pos",new ListTag(6,List.of(new DoubleTag(a.x()+.5),new DoubleTag(a.y()+.5),new DoubleTag(a.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{a.x(),a.y(),a.z()}),"Facing",new ByteTag((byte)facing),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),
                    "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    private static final class Peer implements AutoCloseable{
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> out=new ArrayList<>();
        Peer(StockMapScaling maps,String name,String dimension,double x,StockPlayInventoryOwner inv)throws Exception{
            carrier=maps.carrier(inv,()->true,()->new StockLockedMapDelivery.Pose(name,dimension,x,x,0,false,OptionalLong.of(0)));
            carrier.tick(group->{out.addAll(group);return true;});
        }
        Peer(StockMapScaling maps,String name,String dimension,double x)throws Exception{
            this(maps,name,dimension,x,new StockPlayInventoryOwner(null,0,()->true));
        }
        public void close(){carrier.close();}
    }
    private static PlayMapPackets.Decoration icon(int kind,int x,int z,int rot,String name){
        return new PlayMapPackets.Decoration(kind,(byte)x,(byte)z,(byte)rot,
                name==null?Optional.empty():Optional.of(new StringTag(name)));
    }
    private static List<PlayMapPackets.Decoration> live(boolean both){
        var marks=new ArrayList<>(List.of(icon(21,5,9,8,"blue"),icon(10,2,3,8,"at frame"),
                icon(11,9,10,8,"café 東京"),icon(17,1,1,8,null),icon(1,2,3,4,null)));
        if(both)marks.add(icon(1,3,3,12,null));return marks;
    }
    private static List<PlayMapPackets.Decoration> cold(){
        return List.of(icon(10,2,3,8,"at frame"),icon(11,9,10,8,"café 東京"),icon(17,1,1,8,null),
                icon(21,5,9,8,"blue"),icon(1,2,3,4,null),icon(1,3,3,12,null));
    }
    private static void exact(Peer peer,List<PlayMapPackets.Decoration> marks,boolean locked,boolean first)throws IOException{
        eq(peer.out.size(),1);
        var expected=new PlayMapPackets.Update(7,(byte)1,locked,Optional.of(marks),
                first?Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS)):Optional.empty()).encode();
        eq(Arrays.equals(expected,peer.out.removeFirst()),true);
    }
    private static List<PlayMapPackets.Decoration> richExpected(ListTag banners,boolean both){
        // Use the independently native-verified direct display codec for
        // the rich labels; frame admission must neither reinterpret the
        // NBT nor reorder these existing markers.
        var labels=StockSavedMapDecorations.readDirect(new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),banners,null,null));
        eq(labels.partial(),false);eq(labels.marks().size(),5);
        var out=new ArrayList<PlayMapPackets.Decoration>();
        for(var mark:labels.marks()){
            if(mark.x()==2)eq(mark.name(),Optional.of(new StringTag("plain")));
            if(Math.abs(mark.x())>126||Math.abs(mark.z())>126)continue;
            out.add(new PlayMapPackets.Decoration(mark.kind(),(byte)mark.x(),(byte)mark.z(),(byte)8,mark.name()));
        }
        out.add(icon(1,2,3,4,null));if(both)out.add(icon(1,3,3,12,null));return List.copyOf(out);
    }
    private static List<PlayMapPackets.Decoration> treeExpected(ListTag rows,boolean both){
        var out=new ArrayList<PlayMapPackets.Decoration>();
        for(var raw:rows.elements()){
            var fields=((CompoundTag)raw).children();int[] p=((IntArrayTag)fields.get("pos")).value();
            int dye=fields.get("color") instanceof StringTag d?DyeColor.fromSaved(d.value()).ordinal():0;
            var name=StockSavedMapDecorations.plainLiteralName(fields.get("name"));
            // All fixture coordinates are ordinary in-range 0..15,
            // scale1: each pixel is two blocks and the packet's
            // half-pixel byte recovers that integer coordinate.
            out.add(icon(10+dye,p[0],p[2],8,name==null?null:name.value()));
        }
        out.add(icon(1,2,3,4,null));if(both)out.add(icon(1,3,3,12,null));return List.copyOf(out);
    }
    private static List<PlayMapPackets.Decoration> expected(ListTag rows,boolean rich,boolean tree,boolean both,boolean cold){
        return tree?treeExpected(rows,both):rich?richExpected(rows,both):cold?cold():live(both);
    }
    private static void exercise(Path root,boolean locked,boolean rich)throws Exception{exercise(root,locked,rich,false);}
    private static void exercise(Path root,boolean locked,boolean rich,boolean tree)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        var rawRows=tree?StockBannerTreeIndexTest.frameTreeRows(254):rich?RICH_RAW:RAW;
        var receipt=StockBannerIndex.read(rawRows);
        var packedRows=tree?(ListTag)receipt.pack():rich?RICH_PACKED:PACKED;
        var source=data(locked,rawRows,new ListTag(10,List.of(frameRow(A,99,180))));
        if(tree){
            eq(receipt.capacity(),512);eq(receipt.listOnly(),false);eq(source.replaceableFrameSource(),true);
            eq(rawRows.equals(packedRows),false);
        }
        file(path,source);
        byte[] original=Files.readAllBytes(path),after;
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        // At the exact old combined 256-row limit, a third actual
        // anchor has no reservation authority. It stays unchanged
        // in its physical sidecar rather than reusing another receipt.
        store.initializeIfAbsent(CENTER,tree?List.of(physical(A,4),physical(B,5),physical(new BlockPos(4,64,3),4)):
                List.of(physical(A,4),physical(B,5)),1,()->{});
        var side=store.read(CENTER);
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        var savedFrames=new ListTag(10,List.of(frameRow(A,101,90),frameRow(B,102,270)));
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=world.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),102);
            eq(maps.snapshot(7).contents().banners(),rawRows);
            try(var near=new Peer(maps,"near",OVER,3);var far=new Peer(maps,"far",OVER,800);var other=new Peer(maps,"other",END,3)){
                var listed=Map.of(CENTER,1L);
                owner.tick(List.of(),listed,0,2);
                exact(near,expected(rawRows,rich,tree,false,false),locked,true);
                exact(far,expected(rawRows,rich,tree,false,false),locked,true);eq(other.out.size(),0);
                eq(maps.snapshot(7).contents().banners(),packedRows);eq(maps.snapshot(7).contents().frames(),savedFrames);
                eq(maps.snapshot(7).contents().bannerIndex(),receipt);
                if(tree){
                    eq(maps.snapshot(7).frameEntity(new BlockPos(4,64,3)),-1);
                    eq(maps.snapshot(7).canReserveFrames(Set.of(),new BlockPos(4,64,3)),false);
                    eq(((ListTag)maps.snapshot(7).contents().banners()).elements().size()+2,256);
                }
                eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                for(int t=1;t<=20;t++){
                    owner.tick(List.of(CENTER),listed,t,2);
                    if(t!=20){eq(near.out.size(),0);eq(far.out.size(),0);}
                    else{exact(near,expected(rawRows,rich,tree,true,false),locked,false);
                        exact(far,expected(rawRows,rich,tree,true,false),locked,false);}
                    eq(other.out.size(),0);
                }
                // Repacking the independent saved banner index is not
                // allowed to sort the still-live decoration insertion list.
                world.rescueTick(20);world.checkpointStockMapFrames();after=Files.readAllBytes(path);
                eq(Arrays.equals(original,after),false);owner.unload(CENTER);
            }
        }
        eq(store.read(CENTER).digest(),side.digest());
        Files.write(path,original);
        try(var world=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(path)),true);
            var maps=world.stockMapScaling();eq(maps.snapshot(7).contents().banners(),packedRows);
            eq(maps.snapshot(7).contents().bannerIndex(),StockBannerIndex.read(packedRows));
            eq(maps.snapshot(7).contents().frames(),savedFrames);eq(maps.snapshot(7).locked(),locked);
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),COLORS),true);
            var uuid=new UUID(1290,1);var inv=new PlayerInventory<Stack>();
            inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var raw=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),
                    "Inventory",new ListTag(10,List.of()))),inv,0);
            files.save(uuid,raw);
            var inventory=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
            // Outside the raster: even the unlocked cold map has no drawing.
            try(var peer=new Peer(maps,"cold",OVER,800,inventory)){exact(peer,expected(packedRows,rich,tree,true,true),locked,true);}
        }
    }
    private static void bounds(){
        var frameRows=new ListTag(10,List.of(frameRow(A,99,180)));
        eq(data(true,RAW,frameRows).replaceableFrameSource(),true);
        eq(data(true,RICH_RAW,frameRows).replaceableFrameSource(),true);
        for(var invalidName:List.of("{selector:'@a'}","{score:{name:'p',objective:'x'}}",
                "{nbt:'foo',entity:'@s'}","{text:'click',click_event:{action:'suggest_command',command:'/say hello'}}",
                "{text:'hover',hover_event:{action:'show_text',value:'hello'}}",
                "{translate:'x',with:[{selector:'@a'}]}","{text:'x',extra:[{text:'nested',hover_event:{action:'show_text',value:'y'}}]}",
                "{text:'x',shadow_color:[1f,0f,1f]}","[]")){
            eq(data(true,new ListTag(10,List.of(banner(1,1,null,tag(invalidName)))),frameRows).replaceableFrameSource(),false);
        }
        eq(data(true,new ListTag(10,List.of(WHITE,WHITE)),frameRows).replaceableFrameSource(),true);
        for(var invalid:List.of(new ListTag(10,List.of(banner(1,1,"white",null))),
                new ListTag(10,List.of(banner(1,1,"absent_dye",null))),
                new ListTag(10,List.of(banner(1,1,null,new CompoundTag(Map.of("selector",new StringTag("@a")))))))){
            eq(data(true,invalid,frameRows).replaceableFrameSource(),false);
        }
        var groups=new ArrayList<ArrayList<Tag>>();for(int i=0;i<64;i++)groups.add(new ArrayList<>());
        for(int z=800;z<864;z++)for(int x=800;x<864;x++){
            int hash=("banner-"+x+",64,"+z).hashCode();var group=groups.get((hash^(hash>>>16))&63);
            if(group.size()<4)group.add(banner(x,z,null,null));
        }
        var many=new ArrayList<Tag>();for(int i=0;i<255;i++)many.add(groups.get(i%64).get(i/64));
        var bounded=data(true,new ListTag(10,many),null);eq(bounded.replaceableFrameSource(),true);
        var one=bounded.insertFrame(A,101,90);eq(one!=null,true);eq(one.insertFrame(B,102,270),null);
        // An unrelated banner content/order update cannot pass the
        // frame owner's one-anchor replacement CAS gate.
        var before=data(true,RAW,frameRows);var valid=before.replaceFrame(A,101,90);
        eq(before.validFrameReplacement(valid),true);
        eq(before.validFrameReplacement(data(true,RAW,valid.contents().frames())),false);
        eq(before.validFrameReplacement(data(true,new ListTag(10,List.of(WHITE)),valid.contents().frames())),false);
        // The tree owner is precisely literal and locked. Existing
        // combined raw row budget and same anchor CAS are unchanged.
        var tree=StockBannerTreeIndexTest.frameTreeRows(254);
        var treeSource=data(true,tree,frameRows);
        eq(treeSource.replaceableFrameSource(),true);
        eq(data(false,tree,frameRows).replaceableFrameSource(),false);
        eq(data(false,tree,frameRows).dryRasterSource(),false);
        var replaced=treeSource.replaceFrame(A,101,90);
        eq(treeSource.validFrameReplacement(replaced),true);
        var coldOnly=data(true,replaced.contents().banners(),replaced.contents().frames());
        eq(coldOnly.contents().bannerIndex().equals(replaced.contents().bannerIndex()),false);
        eq(treeSource.validFrameReplacement(coldOnly),false);
        var full=treeSource.insertFrame(B,102,270);eq(full!=null,true);
        eq(full.insertFrame(new BlockPos(4,64,3),103,90),null);
        var richTree=new ArrayList<>(tree.elements());var first=(CompoundTag)richTree.getFirst();
        var fields=new HashMap<>(first.children());fields.put("name",tag("{text:'bold',bold:1b}"));
        richTree.set(0,new CompoundTag(fields));
        eq(data(true,new ListTag(10,richTree),frameRows).replaceableFrameSource(),false);
        var tooWide=StockBannerTreeIndexTest.frameTreeRows(256);
        eq(data(true,tooWide,null).insertFrame(A,101,90),null);
        eq(data(true,tooWide,frameRows).replaceableFrameSource(),false);
    }
    public static void main(String[] args)throws Exception{
        bounds();var root=Files.createTempDirectory("stock-tracking-banner-frame");
        try{
            exercise(root.resolve("locked"),true,false);exercise(root.resolve("unlocked"),false,false);
            exercise(root.resolve("rich-locked"),true,true);exercise(root.resolve("rich-unlocked"),false,true);
            exercise(root.resolve("tree-locked"),true,false,true);
            System.out.println("canonical passive banners + frames: ten physical frame receipts, twenty live and five cold exact packets; locked 254-row native banner tree at cap512 independent of two actual anchors, third/budget/rich/unlocked/CAS refusals");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
