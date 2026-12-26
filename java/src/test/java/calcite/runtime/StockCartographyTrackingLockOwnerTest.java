package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments.Mark;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.time.Clock;
import java.io.IOException;

public final class StockCartographyTrackingLockOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos TABLE=new BlockPos(5,6,5);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Mark MARK=new Mark("minecraft:mansion",15,20,180);
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack map(int count){return new Stack(StockItemData.id("minecraft:filled_map"),count,List.of(
            new Change(Component.MAP_ID,new NumberValue(3)),new Change(Component.MAP_DECORATIONS,new MapMarks(Map.of("+",MARK)))));}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String wire(Stack s)throws Exception{
        var w=new PacketWriter();ITEMS.stockCartographyResultCodec().write(w,s);return HexFormat.of().formatHex(w.toByteArray());
    }
    private static void mapFile(Path path,CompoundTag data)throws IOException{
        Files.createDirectories(path.getParent());
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new NbtCodec.Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data))))));
    }
    private static AuthoritativeMovement.Snapshot pose(){
        var at=new Vec3(TABLE.x()+.5,TABLE.y(),TABLE.z()-.5);var zero=new Vec3(0,0,0);
        return new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                        AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static class Columns implements TicketedStockChunks.Storage{
        final Path dir;
        Columns(Path dir){this.dir=dir;}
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
                    var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)pal.set(TABLE.x(),TABLE.y(),TABLE.z(),R.blockStates().decode(new StringTag("minecraft:cartography_table")));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),pal));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(doc,DIM).packet(),TICKS.read(p,doc.tag()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            eq(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),true);write(after);
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
    private static String packetName(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static final class GUI {
        final StockPlayInventoryOwner owner;
        final Stack[] slots=new Stack[39];
        final List<byte[]> packets=new ArrayList<>();
        int id,state;
        GUI(StockPlayInventoryOwner owner){this.owner=owner;}
        String opened(List<byte[]> out)throws Exception{
            String open=null;
            for(var body:out)if(packetName(body).equals("open_screen")){
                var p=PlayContainerPackets.readOpenScreen(body);eq(p.menu(),24);eq(p.title(),new TranslatedTitle("container.cartography_table"));id=p.container();
                open=HexFormat.of().formatHex(body);
            }
            read(out);eq(open!=null,true);return open;
        }
        void read(List<byte[]> out)throws Exception{
            for(var body:out)switch(packetName(body)){
                case "container_set_content"->{var p=PlayContainerPackets.readContent(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();p.slots().toArray(slots);}
                case "container_set_slot"->{var p=PlayContainerPackets.readSlot(body,ITEMS.stockModelCodec());eq(p.container(),id);state=p.state();slots[p.slot()]=p.stack();}
                default->{}
            }
        }
        void click(int slot,int button,Input action)throws Exception{
            packets.clear();
            var body=PlayContainerPackets.writeClick(new Header(id,state,(short)slot,(byte)button,action.ordinal()),new Predictions(Map.of(),HashedStack.EMPTY),BOUNDS);
            owner.receiveTable(PlayContainerPackets.CLICK_ID,body,packets::add);read(packets);
        }
    }
    private static Tag raw(String text){
        var parsed=CommandSnbtPrefix.read(text,0).orElseThrow();
        eq(parsed.translation(),null);eq(parsed.end(),text.length());return parsed.value();
    }
    private static final int[][] TREE_BANNERS={
            {-60,67,57},{-58,64,32},{-56,69,22},{-53,82,40},{-52,71,-13},
            {-52,84,-34},{-51,66,36},{-50,68,-38},{-49,69,-8},{-49,84,5},
            {-46,86,-43},{-45,64,-41},{-43,65,2},{-40,73,56},{-36,75,21},
            {-31,72,35},{-30,83,-7},{-29,72,-60},{-22,68,-37},{-14,65,16},
            {-14,86,10},{-13,70,-7},{-13,83,-28},{-6,65,-1},{-2,74,-38}};
    private static ListTag largePlain(String style){
        int count=style.equals("plain-tree-25")?25:Integer.parseInt(style.substring("plain-resize-".length()));
        var rows=new ArrayList<Tag>(count);
        boolean cluster=style.equals("plain-tree-25")||count>=256;
        for(int i=0;i<count;i++){
            int[] pos=cluster&&i<TREE_BANNERS.length?TREE_BANNERS[i]:new int[]{(i*37+7)%121-60,120+i/121,(i*53+11)%121-60};
            var m=new LinkedHashMap<String,Tag>();
            m.put("pos",new IntArrayTag(pos));m.put("name",new StringTag("Banner "+i));
            rows.add(new CompoundTag(m));
        }
        return new ListTag(10,rows);
    }
    private static ListTag duplicateBanners(String style){
        var rows=new ArrayList<Tag>();
        if(style.equals("duplicate-plain")){
            rows.addAll(largePlain("plain-resize-13").elements());
            for(int i:new int[]{1,5,0,12,5}){
                var old=(CompoundTag)rows.get(i);
                rows.add(new CompoundTag(Map.of("pos",old.children().get("pos"),
                        "color",new StringTag("red"),"name",new StringTag("Replacement "+i))));
            }
        }else if(style.equals("duplicate-frames")){
            rows.add(raw("{pos:[I;8,64,-8],name:'old'}"));
            rows.add(raw("{pos:[I;8,64,-8],color:'red',name:'new'}"));
        }else{
            rows.addAll(List.of(
                    raw("{pos:[I;-12,64,14],color:'blue',name:{text:'early C',bold:1b}}"),
                    raw("{pos:[I;8,64,-8],color:'red',name:{text:'early A',italic:1b}}"),
                    raw("{pos:[I;16,64,10],color:'lime',name:'B'}"),
                    raw("{pos:[I;-12,64,14],name:{text:'last C 🧭',color:'#a0b1c2'}}"),
                    raw("{pos:[I;8,64,-8],color:'orange',name:'last A'}"),
                    raw("{pos:[I;2,64,-3],color:'yellow',name:{text:'D',bold:0b}}")));
            if(style.equals("duplicate-reactive"))rows.add(raw("{pos:[I;8,64,-8],name:{selector:'@a'}}"));
        }
        return new ListTag(10,rows);
    }
    private static ListTag numericBanners(String style,boolean packed){
        if(style.equals("numeric-plain")){
            return packed?new ListTag(10,List.of(
                    raw("{pos:[I;-48,64,12],color:'red',name:'replacement'}"),
                    raw("{pos:[I;-40,64,12],color:'orange',name:'wrap'}"),
                    raw("{pos:[I;-30,64,12],name:'mixed'}"),
                    raw("{pos:[I;-10,64,12],name:'partial'}"),
                    raw("{pos:[I;-20,64,12],name:'namespaced dye'}"))):
                new ListTag(10,List.of(
                    raw("{pos:[B;-48b,64b,12b],color:'magenta?',name:'byte'}"),
                    raw("{pos:[L;4294967256L,64L,12L],color:'orange',name:'wrap'}"),
                    raw("{pos:[-30s,64,12.9d],color:7b,name:'mixed'}"),
                    raw("{pos:[I;-10,64,12,77],color:'white',name:'partial'}"),
                    raw("{pos:[-20.75d,64.99f,12b],color:'minecraft:red',name:'namespaced dye'}"),
                    raw("{pos:[I;-48,64,12],color:'red',name:'replacement'}")));
        }
        if(style.equals("numeric-rich")){
            return packed?new ListTag(10,List.of(
                    raw("{pos:[I;8,64,-8],name:{text:'Nørth 🧭',color:'#a0b1c2',italic:0b}}"),
                    raw("{pos:[I;16,64,10],color:'lime',name:[' ~',{text:'★',underlined:1b,italic:0b}]}"),
                    raw("{pos:[I;-12,64,14],name:{text:'[',color:'red',bold:1b,extra:[{text:'A',color:'gold'},'] ']}}"))):
                new ListTag(10,List.of(
                    raw("{pos:[B;8b,64b,-8b],color:'white',name:{text:'Nørth 🧭',color:'#a0b1c2',italic:0b}}"),
                    raw("{pos:[L;4294967312L,64L,10L],color:'lime',name:[' ~',{text:'★',underlined:1b,italic:0b}]}"),
                    raw("{pos:[I;-12,64,14,77],color:7b,name:{text:'[',color:'red',bold:1b,extra:[{text:'A',color:'gold'},'] ']}}")));
        }
        if(style.equals("numeric-short"))return new ListTag(10,List.of(raw("{pos:[I;1,2],name:'bad'}")));
        if(style.equals("numeric-extra"))return new ListTag(10,List.of(raw("{pos:[B;8b,64b,-8b],extra:1,name:'bad'}")));
        if(style.equals("numeric-reactive"))return new ListTag(10,List.of(raw("{pos:[B;8b,64b,-8b],name:{selector:'@a'}}")));
        if(style.equals("numeric-wide"))return new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[65]),"name",new StringTag("bound")))));
        return new ListTag(10,List.of(packed?raw("{pos:[I;8,64,-8],name:'single'}"):raw("{pos:[B;8b,64b,-8b],color:'undefined',name:'single'}")));
    }
    private static ListTag clientBanners(String style){
        var rows=new ArrayList<Tag>();
        if(style.equals("client-translate"))rows.addAll(List.of(
                raw("{pos:[I;-12,64,14],color:'blue',name:{translate:'nested',with:[-7b,-32000s,12345,9223372036854770000L,1.25f,-0.125d,{translate:'item.minecraft.map',extra:['!',{keybind:'key.attack'}]}],extra:[{keybind:'key.sneak'},' ★']}}"),
                raw("{pos:[I;16,64,10],color:'lime',name:{translate:'custom.map.missing',fallback:'%2$s — %1$s',with:['Nørth',{keybind:'key.jump',color:'aqua'}]}}"),
                raw("{pos:[I;8,64,-8],color:'red',name:{translate:'filled_map.scale',with:[3,4],type:'translatable',color:'gold',bold:0b}}")));
        else if(style.equals("client-visual"))rows.addAll(List.of(
                raw("{pos:[I;-12,64,14],color:'blue',name:{text:'RGBA',shadow_color:[0.1f,0.5f,0.9f,1.0f],font:'minecraft:uniform',strikethrough:1b}}"),
                raw("{pos:[I;16,64,10],color:'lime',name:{text:'Mixed',shadow_color:[-1s,2b,0.5d,1],bold:0b}}"),
                raw("{pos:[I;8,64,-8],color:'red',name:{text:'Long 🧭',shadow_color:4278190335L,font:':default'}}"),
                raw("{pos:[I;2,64,-3],name:{translate:'item.minecraft.filled_map',with:[{keybind:'key.jump',font:'uniform',shadow_color:5b}],font:'alt',shadow_color:[0d,1d,0.5d,0.25d],extra:[{text:'A',font:'uniform',shadow_color:3s}]}}")));
        else if(style.equals("client-single"))rows.addAll(List.of(
                raw("{pos:[I;8,64,-8],name:{keybind:'key.forward',extra:[{translate:'item.minecraft.filled_map'},' γ'],color:'blue',strikethrough:1b,font:'custom:font_1',shadow_color:0s}}")));
        else if(style.equals("client-eight")){
            for(int i=0;i<8;i++)rows.add(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{i,64,8}),
                    "name",new CompoundTag(Map.of("keybind",new StringTag("key.jump"))))));
        }else {
            String label=switch(style){
                case "client-reactive"->"{translate:'x',with:[{selector:'@a'}]}";
                case "client-hover"->"{translate:'x',with:[{text:'X',hover_event:{action:'show_text',value:'Y'}}]}";
                case "client-shadow"->"{keybind:'key.jump',shadow_color:[0f,0f,1f]}";
                case "client-font"->"{text:'x',font:'Bad:font'}";
                case "client-extra"->"{text:'x',font:'uniform',extra:[{selector:'@a'}]}";
                case "client-frames"->"{keybind:'key.jump'}";
                default->throw new AssertionError(style);
            };
            rows.add(raw("{pos:[I;8,64,-8],name:"+label+"}"));
        }
        return new ListTag(10,rows);
    }
    private static ListTag combinedNumericBanners(String style,boolean packed){
        if(style.equals("combined-normalized"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;-48,64,12],color:'red',name:'replacement'}"),
                raw("{pos:[I;-40,64,12],color:'orange',name:'wrap'}"),
                raw("{pos:[I;-30,64,12],name:'mixed'}"),
                raw("{pos:[I;-10,64,12],name:'partial'}"),
                raw("{pos:[I;-20,64,12],name:'namespaced dye'}"))):
                new ListTag(10,List.of(
                raw("{pos:[B;-48b,64b,12b],color:'magenta?',name:'byte'}"),
                raw("{pos:[L;4294967256L,64L,12L],color:'orange',name:'wrap'}"),
                raw("{pos:[-30s,64,12.9d],color:7b,name:'mixed'}"),
                raw("{pos:[I;-10,64,12,77],color:'white',name:'partial'}"),
                raw("{pos:[-20.75d,64.99f,12b],color:'minecraft:red',name:'namespaced dye'}"),
                raw("{pos:[I;-48,64,12],color:'red',name:'replacement'}")));
        if(style.equals("combined-duplicate"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;8,64,-8],name:'Last'}"),
                raw("{pos:[I;16,64,10],color:'lime',name:'East'}"))):
                new ListTag(10,List.of(
                raw("{pos:[I;8,64,-8],name:'First'}"),
                raw("{pos:[B;8b,64b,-8b],color:'red',name:'Second'}"),
                raw("{pos:[I;16,64,10],color:'lime',name:'East'}"),
                raw("{pos:[L;4294967304L,64L,-8L],color:7b,name:'Last'}")));
        if(style.equals("combined-numeric"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;8,64,-8],name:'Numeric'}"))):
                new ListTag(10,List.of(
                raw("{pos:[B;8b,64b,-8b],color:'undefined',name:'Numeric'}")));
        throw new AssertionError(style);
    }
    private static ListTag combinedBanners(String style){
        if(style.equals("combined-rich"))return new ListTag(10,List.of(raw("{pos:[I;8,64,-8],name:{text:'Rich',bold:1b}}")));
        if(style.equals("combined-short"))return new ListTag(10,List.of(raw("{pos:[I;1,2],name:'bad'}")));
        if(style.equals("combined-extra"))return new ListTag(10,List.of(raw("{pos:[B;8b,64b,-8b],extra:1,name:'bad'}")));
        if(style.equals("combined-badname"))return new ListTag(10,List.of(raw("{pos:[B;8b,64b,-8b],name:17}")));
        if(Set.of("combined-normalized","combined-duplicate","combined-numeric").contains(style))return combinedNumericBanners(style,false);
        int count=switch(style){
            case "combined-three"->3;case "combined-thirteen"->13;case "combined-limit"->249;case "combined-wide"->250;
            default->throw new AssertionError(style);
        };
        var rows=new ArrayList<Tag>(count);
        for(int i=count-1;i>=0;i--){
            var pos=new IntArrayTag(new int[]{(i*37+7)%121-60,120+i/121,(i*53+11)%121-60});
            rows.add(new CompoundTag(Map.of("pos",pos,"name",new StringTag("Banner "+i))));
        }
        return new ListTag(10,rows);
    }
    private static ListTag lenientBanners(String style,boolean packed){
        if(style.equals("lenient-three"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;-12,64,14],color:'blue'}"),
                raw("{pos:[I;16,64,10],color:'lime',name:'East'}"),
                raw("{pos:[I;8,64,-8],color:'red'}"))):
                new ListTag(10,List.of(
                raw("{pos:[I;-12,64,14],color:'blue',name:17}"),
                raw("{pos:[I;16,64,10],color:'lime',name:'East'}"),
                raw("{pos:[I;8,64,-8],color:'red',name:[]}")));
        if(style.equals("lenient-seven"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;-40,64,8],color:'orange'}"),
                raw("{pos:[I;-30,64,8],color:'yellow'}"),
                raw("{pos:[I;-20,64,8],color:'lime'}"),
                raw("{pos:[I;-10,64,8],color:'blue'}"),
                raw("{pos:[I;20,64,8],name:{keybind:'key.jump'}}"),
                raw("{pos:[I;-50,64,8],color:'green'}"))):
                new ListTag(10,List.of(
                raw("{pos:[I;-50,64,8],color:'red',name:-7b}"),
                raw("{pos:[I;-40,64,8],color:'orange',name:[B;1b,-2b]}"),
                raw("{pos:[I;-30,64,8],color:'yellow',name:[I;1,2]}"),
                raw("{pos:[I;-20,64,8],color:'lime',name:1.25f}"),
                raw("{pos:[I;-10,64,8],color:'blue',name:[L;1L,2L]}"),
                raw("{pos:[I;20,64,8],name:{keybind:'key.jump'}}"),
                raw("{pos:[I;-50,64,8],color:'green',name:9223372036854770000L}")));
        if(style.equals("lenient-single"))return packed?new ListTag(10,List.of(
                raw("{pos:[I;8,64,-8]}"))):
                new ListTag(10,List.of(
                raw("{pos:[I;8,64,-8],name:-0.125d}")));
        if(style.equals("lenient-eight")){
            var many=new ArrayList<Tag>();
            for(int i=0;i<8;i++)many.add(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{i,64,8}),"name",new IntTag(i))));
            return new ListTag(10,many);
        }
        if(style.equals("lenient-wide"))return new ListTag(10,List.of(new CompoundTag(Map.of(
                "pos",new IntArrayTag(new int[]{1,64,2}),"name",new IntArrayTag(new int[65])))));
        return new ListTag(10,List.of(raw(switch(style){
            case "lenient-reactive"->"{pos:[I;8,64,-8],name:{selector:'@a'}}";
            case "lenient-list"->"{pos:[I;8,64,-8],name:['text',2]}";
            case "lenient-frames"->"{pos:[I;8,64,-8],name:1}";
            case "lenient-row"->"{pos:[I;1,2],name:1}";
            default->throw new AssertionError(style);
        })));
    }
    private static ListTag labels(String style){
        if(style.startsWith("lenient-"))return lenientBanners(style,false);
        if(style.startsWith("combined-"))return combinedBanners(style);
        if(style.startsWith("client-"))return clientBanners(style);
        if(style.startsWith("numeric-"))return numericBanners(style,false);
        if(style.startsWith("duplicate-"))return duplicateBanners(style);
        if(style.startsWith("plain-resize-")||style.equals("plain-tree-25"))return largePlain(style);
        if(style.equals("plain")||style.endsWith("frames"))return new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{8,64,-8}),
                "color",new StringTag("red"),"name",new StringTag("north")))));
        if(style.equals("seven-collision")||style.equals("eight")){
            var many=new ArrayList<Tag>();
            for(int x:new int[]{41,-54,20,-6,9,5,-53,-47}){
                if(many.size()==7&&style.equals("seven-collision"))break;
                many.add(new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x,64,9}),
                        "name",new CompoundTag(Map.of("text",new StringTag("Chain "+x),"bold",new ByteTag((byte)1))))));
            }
            return new ListTag(10,many);
        }
        if(style.equals("plain-reverse"))return new ListTag(10,List.of(
                raw("{pos:[I;-12,64,14],color:'blue',name:'west'}"),
                raw("{pos:[I;16,64,10],color:'lime',name:'east'}"),
                raw("{pos:[I;8,64,-8],color:'red',name:'north'}")));
        if(style.equals("interactive"))return new ListTag(10,List.of(raw("{pos:[I;8,64,-8],color:'red',name:{text:'x',click_event:{action:'suggest_command',command:'/say hello'}}}")));
        if(style.equals("oversized"))return new ListTag(10,List.of(new CompoundTag(Map.of(
                "pos",new IntArrayTag(new int[]{8,64,-8}),"name",new CompoundTag(Map.of("text",new StringTag("x".repeat(16385))))))));
        var rows=new ArrayList<Tag>(List.of(
                raw("{pos:[I;8,64,-8],color:'red',name:{text:'Nørth 🧭',color:'#a0b1c2',italic:0b}}"),
                raw("{pos:[I;16,64,10],color:'lime',name:[' ~',{text:'★',underlined:1b,italic:0b}]}"),
                raw("{pos:[I;-12,64,14],color:'blue',name:{text:'[',color:'red',bold:1b,extra:[{text:'A',color:'gold'},'] ']}}")));
        if(style.equals("reverse"))Collections.reverse(rows);
        else if(style.equals("collision"))rows.add(raw("{pos:[I;2,64,-3],color:'red',name:{text:'Collision',bold:1b}}"));
        return new ListTag(10,rows);
    }
    private static String exercise(Path root,StockCraftingRecipes recipes,String scenario,String style)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        String extra="glass_pane";var step=StockItemTransient.MapStep.LOCK;
        boolean combinedNumeric=Set.of("combined-normalized","combined-duplicate","combined-numeric").contains(style);
        boolean frameMulti=combinedNumeric||Set.of("combined-three","combined-thirteen","combined-limit").contains(style);
        boolean numericFrames=style.equals("saved-numeric-frames")||frameMulti;
        boolean extended=!style.equals("plain"),frameCopy=style.equals("saved-frames")||numericFrames,tracking=!scenario.equals("nontracking");
        long copiedFrameIcons=numericFrames?6L:3L;
        boolean large=style.startsWith("plain-resize-")||style.equals("plain-tree-25");
        boolean duplicate=style.equals("duplicate-rich")||style.equals("duplicate-plain");
        boolean normalized=Set.of("numeric-plain","numeric-rich","numeric-single").contains(style);
        boolean clientRich=Set.of("client-translate","client-visual","client-single").contains(style);
        boolean lenient=Set.of("lenient-three","lenient-seven","lenient-single").contains(style);
        boolean ordered=large||duplicate||normalized||clientRich||frameMulti||lenient||Set.of("reverse","collision","plain-reverse","seven-collision").contains(style);
        boolean positive=(scenario.equals("fresh")||scenario.equals("passive")||scenario.equals("nontracking"))&&
                (style.equals("plain")||style.equals("rich")||frameCopy||ordered)&&!style.equals("plain-resize-257");
        boolean named=!scenario.equals("passive");
        var sourceStack=named?map(1):new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(3))));
        var folder=root.resolve("data/minecraft/maps");var source=folder.resolve("3.dat");var index=folder.resolve("last_id.dat");
        byte[] pixels=new byte[16384];pixels[5]=42;pixels[16383]=(byte)215;
        var banner=labels(style);
        var expectedBanner=large||duplicate||normalized||clientRich||frameMulti||lenient?null:ordered?new ListTag(10,style.equals("collision")?
                List.of(banner.elements().get(0),banner.elements().get(3),banner.elements().get(1),banner.elements().get(2)):
                style.equals("seven-collision")?java.util.stream.Stream.concat(java.util.stream.Stream.of(banner.elements().getLast()),
                        banner.elements().subList(0,6).stream()).toList():banner.elements().reversed()):banner;
        Tag frames=(numericFrames||style.startsWith("combined-"))?new ListTag(10,List.of(
                raw("{pos:[B;-22b,60b,-10b],rotation:-95s,entity_id:10b}"),
                raw("{pos:[L;4294967280L,60L,5L],rotation:4294967386L,entity_id:4294967307L}"),
                raw("{pos:[-8.75f,60.5f,-3.25f],rotation:-10.3f,entity_id:12.9d}"),
                raw("{pos:[I;-5,60,4,777],rotation:270,entity_id:13}"),
                raw("{pos:[L;4L,62L,10L],rotation:180d,entity_id:4294967306L}"),
                raw("{pos:[I;-16,60,5],rotation:45,entity_id:14}"),
                raw("{pos:[-2s,60,8.9d],rotation:180f,entity_id:-3s}"))):
                frameCopy?new ListTag(10,List.of(
                raw("{pos:[I;4,64,4],rotation:90,entity_id:99}"),
                raw("{pos:[I;-12,60,9],rotation:-180,entity_id:100}"),
                raw("{pos:[I;16,64,-15],rotation:270,entity_id:101}"))):
                style.equals("malformed-frames")?new ListTag(10,List.of(raw("{pos:[I;4,64],rotation:90,entity_id:99}"))):
                style.equals("saved-numeric-bad-frames")?new ListTag(10,List.of(raw("{pos:[B;4b,64b,4b],rotation:'bad',entity_id:99}"))):
                style.equals("saved-numeric-wide-frames")?new ListTag(10,List.of(new CompoundTag(Map.of("pos",new IntArrayTag(new int[65]),"rotation",new IntTag(90),"entity_id",new IntTag(99))))):
                style.equals("saved-numeric-extra-frames")?new ListTag(10,List.of(raw("{pos:[B;4b,64b,4b],rotation:90,entity_id:99,extra:1}"))):
                (style.equals("duplicate-frames")||style.equals("numeric-frames")||style.equals("client-frames")||style.equals("lenient-frames"))?new ListTag(10,List.of(raw("{pos:[I;4,64,4],rotation:90,entity_id:99}"))):null;
        var sourceData=new StockMapScaling.MapData("minecraft:overworld",0,0,0,tracking,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(pixels),banner,frames,null));
        mapFile(source,sourceData.packedData());
        mapFile(index,new CompoundTag(Map.of("map",new IntTag(3))));var sourceBytes=Files.readAllBytes(source);var indexBytes=Files.readAllBytes(index);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var inv=new PlayerInventory<Stack>();inv.setSlot(0,8,sourceStack);inv.setSlot(1,8,item(extra,1));
        UUID uuid=new UUID(2026,3);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,8));
        var out=new ArrayList<String>();var cols=new Columns(root.resolve("physical-region"));Files.createDirectories(cols.dir);
        var age=new AtomicLong(5);var refs=new LivePlayWorld[1];
        try(var saved=SavedWorldStart.open(root);
            var level=new TicketedStockLevel(2,1,cols,p->{throw new AssertionError("no generation");},new Immediate(),false,TICKS,age::get,DIM);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("no block tick");}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid tick");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{refs[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            for(var p:level.fullDemand()){eq(level.startWork(p,true),true);eq(level.startWork(p,false),false);eq(level.available(p),true);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)throw new AssertionError("table clone changed terrain");});refs[0]=world;world.bind(sim);
            var shapes=MovementShapeCatalog.builtin();var publications=new LiveBlockPublications();var seeds=publications.soundSeeds("minecraft:overworld");
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError("direct sound holder");}
                public void stockSound(BlockPos p,String id,float v,float pitch){publications.stockBlockSound("minecraft:overworld",p,id,v,pitch,seeds.getAsLong());}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,64);
            var stations=new LiveStockStations(world,level,blocks,recipes.stations());var maps=saved.stockMapScaling();
            var owner=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),8,()->true,recipes,maps,files.stockInventory());owner.ingress().attach();
            if(lenient){
                eq(StockSavedMapDecorations.read(maps.snapshot(3).contents()),null);
                eq(StockSavedMapDecorations.copyableBannerLabels(banner),false);
                eq(maps.snapshot(3).lockedCopy(false),null);
                eq(maps.fixedFrameMapEligible(3),false);
            }
            if(clientRich){
                // Original generic copy and team text gates stay closed.
                eq(StockSavedMapDecorations.copyableBannerLabels(banner),false);
                eq(maps.snapshot(3).lockedCopy(false),null);
            }
            if(scenario.equals("passive")||scenario.equals("dynamic")){
                // Existing ordinary passive holding: off-dimension bare map
                // leaves native saved decorations unchanged; same dimension
                // named/player marks change the current runtime projection.
                String dim=scenario.equals("passive")?"minecraft:the_end":"minecraft:overworld";
                var observed=new ArrayList<byte[]>();
                try(var c=maps.carrier(owner,()->true,()->new StockLockedMapDelivery.Pose("collector",dim,3,5,135,false,OptionalLong.of(0)))){
                    c.tick(group->{observed.addAll(group);return true;});
                }
                eq(observed.size(),1);eq(maps.savedOnlyLockSource(3,maps.snapshot(3)),positive);
            }
            if(scenario.equals("frame")||scenario.equals("nested")){
                var frameItem=new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(3)))));
                var frame=new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),"Fixed",new ByteTag((byte)0),
                        "UUID",LiveItemEntities.uuidTag(new UUID(2026,20)),"block_pos",new IntArrayTag(new int[]{4,64,4}),
                        "Pos",new ListTag(6,List.of(new DoubleTag(4),new DoubleTag(64),new DoubleTag(4))),"Item",frameItem));
                var row=scenario.equals("nested")?new CompoundTag(Map.of("id",new StringTag("minecraft:painting"),
                        "Passengers",new ListTag(10,List.of(frame)))):frame;
                var entityDir=root.resolve("physical-frames");Files.createDirectories(entityDir);
                var store=new ItemEntityAnvil(entityDir);store.initializeIfAbsent(CENTER,List.of(row),1,()->{});
                var before=store.read(CENTER);var allocator=new AtomicInteger(100);
                var entities=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,allocator::incrementAndGet,
                        ()->{throw new AssertionError("saved UUID");});
                entities.bindFixedFrameTracking(maps::fixedFrameMapEligible,st->maps.tickFixedFrame("minecraft:overworld",st),
                        maps::notePhysicalMapFrame);
                entities.activate(CENTER);eq(allocator.get(),100);
                eq(maps.savedOnlyLockSource(3,maps.snapshot(3)),false);
                entities.unload(CENTER);eq(maps.savedOnlyLockSource(3,maps.snapshot(3)),false);
                eq(store.read(CENTER).digest(),before.digest());eq(store.read(CENTER).entities(),before.entities());
            }
            var use=new LiveBlockUseIngress(world,blocks,owner,StockCartographyTrackingLockOwnerTest::pose,()->false,0,32,p->true,p->false,b->true,h->{},null,false,shapes,uuid);
            use.withStations(stations);use.withPlayerEntity(1);
            var opened=new ArrayList<byte[]>();use.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,TABLE.pack(),PlayerBlockUse.Face.UP.ordinal(),.5F,1F,.5F,false,false,1)),opened::add,CENTER::equals);
            var gui=new GUI(owner);String open=gui.opened(opened);
            gui.click(0,0,Input.SWAP);gui.click(1,1,Input.SWAP);
            if(!positive){
                eq(gui.slots[2],null);eq(Files.notExists(folder.resolve("4.dat")),true);
                eq(publications.drain().size(),0);
                owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(gui.id),ignored->{});
                eq(owner.tableOpen(),false);eq(Arrays.equals(sourceBytes,Files.readAllBytes(source)),true);
                eq(Arrays.equals(indexBytes,Files.readAllBytes(index)),true);
                return "";
            }
            if(extended)out.add(ordered?scenario+" "+style:scenario);
            out.add(open);
            var preview=gui.slots[2];eq(preview.count(),1);eq(ITEMS.effective(preview,Component.MAP_POST_PROCESSING),step);
            out.add(wire(preview));
            if((frameCopy||ordered)&&scenario.equals("passive")){
                // Native allocates and keeps the made map even if the
                // first reverse inventory move fits nowhere. Its copied
                // initial icons belong to that one live map ID.
                for(int i=0;i<PlayerInventory.SLOTS;i++)owner.inventory().setSlot(i,8,item("stone",64));
                gui.click(2,0,Input.QUICK_MOVE);
                var made=gui.slots[2];
                eq(ITEMS.effective(made,Component.MAP_ID),new NumberValue(4));
                eq(ITEMS.effective(made,Component.MAP_POST_PROCESSING),null);
                eq(gui.slots[0].count(),1);eq(gui.slots[1].count(),1);
                eq(publications.drain().size(),0);eq(maps.fixedFrameMapEligible(4),ordered&&!tracking);
                gui.click(2,0,Input.QUICK_MOVE);eq(gui.slots[2],made);eq(Files.notExists(folder.resolve("5.dat")),true);
                owner.inventory().setSlot(8,8,null);
            }
            gui.click(2,0,Input.QUICK_MOVE);eq(gui.slots[0],null);eq(gui.slots[1],null);eq(gui.slots[2],null);
            var received=owner.inventory().slot(8,8);
            eq(ITEMS.effective(received,Component.MAP_ID),new NumberValue(4));
            eq(ITEMS.effective(received,Component.MAP_POST_PROCESSING),null);
            out.add(wire(received));
            var sounds=publications.drain();eq(sounds.size(),1);out.add(HexFormat.of().formatHex(sounds.getFirst().body()));
            owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(gui.id),ignored->{});
            if(named)eq(owner.savedExplorerTarget(StockLockedMapDelivery.explorerTarget(received)),true);
            var data=maps.snapshot(4);eq(data.locked(),true);eq(data.tracking(),tracking);
            if(combinedNumeric){
                expectedBanner=(ListTag)data.contents().banners();
                var canonical=combinedNumericBanners(style,true);
                eq(expectedBanner.elements().size(),canonical.elements().size());
                eq(new HashSet<>(expectedBanner.elements()),new HashSet<>(canonical.elements()));
            }else if(lenient){
                expectedBanner=(ListTag)data.contents().banners();
                var canonical=lenientBanners(style,true);
                eq(expectedBanner.elements().size(),canonical.elements().size());
                eq(new HashSet<>(expectedBanner.elements()),new HashSet<>(canonical.elements()));
            }else if(normalized){
                expectedBanner=(ListTag)data.contents().banners();
                var expectedRows=numericBanners(style,true);
                eq(expectedBanner.elements().size(),expectedRows.elements().size());
                eq(new HashSet<>(expectedBanner.elements()),new HashSet<>(expectedRows.elements()));
            }else if(large||duplicate||clientRich||frameMulti){
                // Native packed order is the independent exact stdout
                // witness below. Verify last raw banner per position
                // (all of them for unique input) and the physical cold list.
                expectedBanner=(ListTag)data.contents().banners();
                var last=new LinkedHashMap<Tag,Tag>();
                for(var row:banner.elements())last.put(((CompoundTag)row).children().get("pos"),row);
                eq(expectedBanner.elements().size(),last.size());
                eq(new HashSet<>(expectedBanner.elements()),new HashSet<>(last.values()));
            }
            eq(data.contents().banners(),expectedBanner);eq(Arrays.equals(data.contents().colors().value(),pixels),true);
            if(ordered){
                var signature=new ArrayList<String>();
                for(var row:expectedBanner.elements()){
                    int[] pos=((IntArrayTag)((CompoundTag)row).children().get("pos")).value();
                    signature.add(pos[0]+","+pos[1]+","+pos[2]);
                }
                out.add(String.join(" ",signature));
                eq(maps.fixedFrameMapEligible(4),!frameCopy&&!tracking);
            }
            eq(data.contents().frames(),null);
            if(frameCopy)eq(maps.fixedFrameMapEligible(4),false);
            var packets=new ArrayList<byte[]>();try(var carrier=maps.carrier(owner,()->true,
                    ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",3,5,135,false,OptionalLong.of(0)))){
                carrier.tick(group->{packets.addAll(group);return true;});
            }
            eq(packets.size(),1);out.add(HexFormat.of().formatHex(packets.getFirst()));
            if(ordered)eq(maps.fixedFrameMapEligible(4),!frameCopy&&!tracking&&!named);
            if(frameCopy){
                eq(PlayMapPackets.decode(packets.getFirst()).decorations().orElseThrow().stream().filter(d->d.type()==1).count(),copiedFrameIcons);
                // Closing an ordinary holder is not a map-world restart.
                var rejoined=new ArrayList<byte[]>();
                try(var carrier=maps.carrier(owner,()->true,
                        ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",3,5,135,false,OptionalLong.of(0)))){
                    carrier.tick(group->{rejoined.addAll(group);return true;});
                }
                eq(rejoined.size(),1);
                if(numericFrames)out.add(HexFormat.of().formatHex(rejoined.getFirst()));
                eq(PlayMapPackets.decode(rejoined.getFirst()).decorations().orElseThrow().stream().filter(d->d.type()==1).count(),copiedFrameIcons);
                eq(maps.fixedFrameMapEligible(4),false);
            }
            eq(Files.notExists(folder.resolve("5.dat")),true);
            if(extended)files.save(uuid,StockPlayerSlots.write(files.load(uuid).orElseThrow().data(),owner.inventory(),8));
        }
        eq(Arrays.equals(sourceBytes,Files.readAllBytes(source)),true);eq(Arrays.equals(indexBytes,Files.readAllBytes(index)),false);
        try(var saved=SavedWorldStart.open(root)){
            var data=saved.stockMapScaling().snapshot(4);
            eq(data.locked(),true);eq(data.tracking(),tracking);eq(data.contents().banners(),expectedBanner);
            eq(data.contents().frames(),null);
            if(extended){
                var maps=saved.stockMapScaling();
                if(frameCopy||ordered)eq(maps.fixedFrameMapEligible(4),!tracking);
                var owner=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),8,()->true,recipes,maps,files.stockInventory());
                var packets=new ArrayList<byte[]>();
                try(var carrier=maps.carrier(owner,()->true,
                        ()->new StockLockedMapDelivery.Pose("collector","minecraft:overworld",3,5,135,false,OptionalLong.of(0)))){
                    carrier.tick(group->{packets.addAll(group);return true;});
                }
                eq(packets.size(),1);out.add(HexFormat.of().formatHex(packets.getFirst()));
                if(frameCopy)eq(PlayMapPackets.decode(packets.getFirst()).decorations().orElseThrow().stream().filter(d->d.type()==1).count(),0L);
            }
        }
        var cold=cols.read(CENTER).orElseThrow();eq(cold.position(),CENTER);SavedChunkFeed.decodeStock(cold,DIM);
        return String.join("\n",out)+"\n";
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2){calcite.test.StandaloneSkip.missing("pinned stock bundle and registry export");return;}
        var recipes=StockCraftingRecipes.load(Path.of(args[0]),PinnedVanillaRegistrySnapshot.load(Path.of(args[1])));
        var root=Files.createTempDirectory("stock-cartography-copy");
        try{
            if(args.length<3||args[2].equals("--native-table")){
                var out=exercise(root.resolve("fresh"),recipes,"fresh","plain")+exercise(root.resolve("passive"),recipes,"passive","plain");
                for(var denied:List.of("dynamic","frame","nested"))eq(exercise(root.resolve(denied),recipes,denied,"plain"),"");
                if(args.length>2){System.out.print(out);return;}
                eq(digest(out),"10554a0aa377446e2da37464b90c8e3dfe865ecd3fc446591b0ffc9711133a41");
            }
            if(args.length<3||args[2].equals("--native-rich")){
                var rich=new StringBuilder();
                for(var scenario:List.of("fresh","passive","nontracking"))rich.append(exercise(root.resolve("rich-"+scenario),recipes,scenario,"rich"));
                for(var style:List.of("interactive","oversized"))eq(exercise(root.resolve(style),recipes,"fresh",style),"");
                eq(exercise(root.resolve("rich-dynamic"),recipes,"dynamic","rich"),"");
                if(args.length>2){System.out.print(rich);return;}
                eq(digest(rich.toString()),"57e57436cf52d90567c5d09b3bc54da422199cbc34882012c8c54242e30670f7");
            }
            if(args.length<3||args[2].equals("--native-banner-order")){
                var order=new StringBuilder();
                order.append(exercise(root.resolve("reverse"),recipes,"fresh","reverse"));
                order.append(exercise(root.resolve("collision"),recipes,"passive","collision"));
                order.append(exercise(root.resolve("plain-reverse"),recipes,"nontracking","plain-reverse"));
                order.append(exercise(root.resolve("seven-collision"),recipes,"fresh","seven-collision"));
                eq(exercise(root.resolve("eight-denied"),recipes,"fresh","eight"),"");
                eq(exercise(root.resolve("reverse-dynamic"),recipes,"dynamic","reverse"),"");
                if(args.length>2){System.out.print(order);return;}
                eq(digest(order.toString()),"2cc3508b0be6ce1150f98ecd2426af24a2537aea611c816ef803ae7d08a90c33");
            }
            if(args.length<3||args[2].equals("--native-large-banner-order")){
                var largeOrder=new StringBuilder();
                largeOrder.append(exercise(root.resolve("resize-13"),recipes,"fresh","plain-resize-13"));
                largeOrder.append(exercise(root.resolve("resize-49"),recipes,"passive","plain-resize-49"));
                largeOrder.append(exercise(root.resolve("tree-25"),recipes,"fresh","plain-tree-25"));
                largeOrder.append(exercise(root.resolve("resize-256"),recipes,"nontracking","plain-resize-256"));
                eq(exercise(root.resolve("resize-257-denied"),recipes,"fresh","plain-resize-257"),"");
                if(args.length>2){System.out.print(largeOrder);return;}
                eq(digest(largeOrder.toString()),"abc6adf96e6cace7e3941fe217e0fee3c18f83adc085e0b24514ae48a0490b29");
            }
            if(args.length<3||args[2].equals("--native-duplicate-banner-lock")){
                var duplicates=new StringBuilder();
                duplicates.append(exercise(root.resolve("duplicate-rich"),recipes,"fresh","duplicate-rich"));
                duplicates.append(exercise(root.resolve("duplicate-plain"),recipes,"passive","duplicate-plain"));
                duplicates.append(exercise(root.resolve("duplicate-nontracking"),recipes,"nontracking","duplicate-rich"));
                eq(exercise(root.resolve("duplicate-reactive-denied"),recipes,"fresh","duplicate-reactive"),"");
                eq(exercise(root.resolve("duplicate-frames-denied"),recipes,"fresh","combined-rich"),"");
                eq(exercise(root.resolve("duplicate-dynamic-denied"),recipes,"dynamic","duplicate-rich"),"");
                if(args.length>2){System.out.print(duplicates);return;}
                eq(digest(duplicates.toString()),"5e1198995bf49636f828f847d7d65d8e0caac302203db28c658bf5c5e3e5dfde");
            }
            if(args.length<3||args[2].equals("--native-numeric-banner-lock")){
                var numeric=new StringBuilder();
                numeric.append(exercise(root.resolve("numeric-plain"),recipes,"fresh","numeric-plain"));
                numeric.append(exercise(root.resolve("numeric-rich"),recipes,"passive","numeric-rich"));
                numeric.append(exercise(root.resolve("numeric-single"),recipes,"nontracking","numeric-single"));
                for(var denied:List.of("numeric-short","numeric-extra","numeric-reactive","numeric-wide","combined-short"))
                    eq(exercise(root.resolve("numeric-denied-"+denied),recipes,"fresh",denied),"");
                eq(exercise(root.resolve("numeric-dynamic"),recipes,"dynamic","numeric-rich"),"");
                if(args.length>2){System.out.print(numeric);return;}
                eq(digest(numeric.toString()),"2a229ad4d325c8082453e9fde97e970e551ae9abf661ba336cb422bced1c12e5");
            }
            if(args.length<3||args[2].equals("--native-numeric-frames")){
                var numericFrame=new StringBuilder();
                for(var scenario:List.of("fresh","passive","nontracking"))
                    numericFrame.append(exercise(root.resolve("numeric-frame-"+scenario),recipes,scenario,"saved-numeric-frames"));
                for(var denied:List.of("frame","nested","dynamic"))
                    eq(exercise(root.resolve("numeric-frame-denied-"+denied),recipes,denied,"saved-numeric-frames"),"");
                for(var denied:List.of("saved-numeric-bad-frames","saved-numeric-wide-frames","saved-numeric-extra-frames"))
                    eq(exercise(root.resolve(denied),recipes,"fresh",denied),"");
                if(args.length>2){System.out.print(numericFrame);return;}
                eq(digest(numericFrame.toString()),"4a77efe27c3d9bd1f17899cafdb11d362d4c4840178280122a3f44ae16a27004");
            }
            if(args.length<3||args[2].equals("--native-client-label-lock")){
                var client=new StringBuilder();
                client.append(exercise(root.resolve("client-translate"),recipes,"fresh","client-translate"));
                client.append(exercise(root.resolve("client-visual"),recipes,"passive","client-visual"));
                client.append(exercise(root.resolve("client-single"),recipes,"nontracking","client-single"));
                for(var denied:List.of("client-reactive","client-hover","client-shadow","client-font","client-extra","client-eight","client-frames"))
                    eq(exercise(root.resolve(denied),recipes,"fresh",denied),"");
                for(var denied:List.of("frame","nested","dynamic"))
                    eq(exercise(root.resolve("client-denied-"+denied),recipes,denied,"client-translate"),"");
                if(args.length>2){System.out.print(client);return;}
                eq(digest(client.toString()),"c43d96e0de678a3e81be200b9e2ed8361b149afcf43005c112f9337ab01be1d0");
            }
            if(args.length<3||args[2].equals("--native-combined-decoration-lock")){
                var combined=new StringBuilder();
                combined.append(exercise(root.resolve("combined-three"),recipes,"fresh","combined-three"));
                combined.append(exercise(root.resolve("combined-thirteen"),recipes,"passive","combined-thirteen"));
                combined.append(exercise(root.resolve("combined-limit"),recipes,"nontracking","combined-limit"));
                for(var denied:List.of("combined-wide","combined-rich","combined-short","combined-extra","combined-badname"))
                    eq(exercise(root.resolve(denied),recipes,"fresh",denied),"");
                for(var denied:List.of("frame","nested","dynamic"))
                    eq(exercise(root.resolve("combined-source-"+denied),recipes,denied,"combined-three"),"");
                if(args.length>2){System.out.print(combined);return;}
                eq(digest(combined.toString()),"1224d6ed5ca41852f8c894719ae3c99a493f491a84c672e32f5fae2b14862ef4");
            }
            if(args.length<3||args[2].equals("--native-lenient-name-lock")){
                var lenient=new StringBuilder();
                lenient.append(exercise(root.resolve("lenient-three"),recipes,"fresh","lenient-three"));
                lenient.append(exercise(root.resolve("lenient-seven"),recipes,"passive","lenient-seven"));
                lenient.append(exercise(root.resolve("lenient-single"),recipes,"nontracking","lenient-single"));
                for(var denied:List.of("lenient-reactive","lenient-list","lenient-wide","lenient-eight","lenient-frames","lenient-row"))
                    eq(exercise(root.resolve(denied),recipes,"fresh",denied),"");
                for(var denied:List.of("frame","nested","dynamic"))
                    eq(exercise(root.resolve("lenient-source-"+denied),recipes,denied,"lenient-three"),"");
                if(args.length>2){System.out.print(lenient);return;}
                eq(digest(lenient.toString()),"20da7ff3fcebf119904f8757a898e1a00f43aaf9a51ebf8667f9b635c7518784");
            }
            if(args.length<3||args[2].equals("--native-combined-numeric-banner-lock")){
                var combinedNumeric=new StringBuilder();
                combinedNumeric.append(exercise(root.resolve("combined-normalized"),recipes,"fresh","combined-normalized"));
                combinedNumeric.append(exercise(root.resolve("combined-duplicate"),recipes,"passive","combined-duplicate"));
                combinedNumeric.append(exercise(root.resolve("combined-numeric"),recipes,"nontracking","combined-numeric"));
                for(var denied:List.of("frame","nested","dynamic"))
                    eq(exercise(root.resolve("combined-normalized-source-"+denied),recipes,denied,"combined-normalized"),"");
                if(args.length>2){System.out.print(combinedNumeric);return;}
                eq(digest(combinedNumeric.toString()),"a7127d420396c9e79741b517e93b37431a6fda555013d335a97de45308edacac");
            }
            var frames=new StringBuilder();
            for(var scenario:List.of("fresh","passive","nontracking"))frames.append(exercise(root.resolve("frames-"+scenario),recipes,scenario,"saved-frames"));
            eq(exercise(root.resolve("frames-observed"),recipes,"frame","saved-frames"),"");
            eq(exercise(root.resolve("frames-dynamic"),recipes,"dynamic","saved-frames"),"");
            eq(exercise(root.resolve("frames-malformed"),recipes,"fresh","malformed-frames"),"");
            if(args.length>2&&args[2].equals("--native-frames"))System.out.print(frames);
            else {
                eq(digest(frames.toString()),"b12135610d8cfd2fa53b71ab630d6af09ed2fa71003fc2874076ad9bb6bf249b");
                System.out.println("saved-only map LOCK: passive rich banners, exact live/durable bounded plain/rich banner order including duplicate replacement and resize/tree, actual transient copied saved frame icons during live owner, no frame index saved, cold packet excludes old frames, actual frame/dynamic/invalid sources refused");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static String digest(String data)throws Exception{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(data.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
