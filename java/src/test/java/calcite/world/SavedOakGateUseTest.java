package calcite.world;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayBlockUseBinding;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedOakGateUse;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.StockInventoryTcpTest.bytes;
import static calcite.world.StockInventoryTcpTest.player;

public final class SavedOakGateUseTest {
    private static final UUID ACTOR=new UUID(709,1), OTHER=new UUID(709,2);
    private static final ChunkPos CENTER=SavedWorldTcpAdmissionTest.CENTER;
    private static final BlockPos GATE=new BlockPos(-4,64,-4), POWERED=new BlockPos(-7,64,-4), CROWDED=new BlockPos(-4,64,-8);

    public static void main(String[] args)throws Exception{
        var official=load("native");
        var original=load("calcite");
        equal(original,official);
        Path root=Files.createTempDirectory("authored-oak-gate");
        try{run(root,official);}
        finally{
            try(var all=Files.walk(root)){
                for(var file:all.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
        System.out.println("Saved oak gate: genuine Play use, exact state/observer sound/event, closed authority bounds, real Anvil reopen.");
    }

    private static void run(Path root,Map<String,String> nativeRows)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=root.resolve("dimensions/fixture/deep/region");
        seed(folder,nativeRows);
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var paper=new CompoundTag(Map.of("id",new StringTag("minecraft:paper"),"count",new IntTag(1),"Slot",new ByteTag((byte)2)));
        files.save(ACTOR,player(new CompoundTag(Map.of("Inventory",new ListTag(10,List.of(paper)))),"gate-owner"));
        var current=root.resolve("players/data/"+ACTOR+".dat");
        byte[] saveBefore=Files.readAllBytes(current);
        var saved=files.load(ACTOR).orElseThrow().data();
        var inv=StockPlayerSlots.restore(saved);
        var feed=SavedWorldTcpAdmissionTest.feed(root);
        byte[] chunkBefore=feed.read(CENTER).orElseThrow().encode();
        try(var world=SavedWorldStart.open(root)){
            require(world.metadata().name().equals("Earlier world"),"authored locked world");
            var lighting=SavedLightingWorld.open(feed,CENTER).orElseThrow();
            var author=new Handler(lighting,inv,((IntTag)saved.children().get("SelectedItemSlot")).value());
            var binding=new PlayBlockUseBinding<>(new PlayerBlockUse<>(author));
            var simulatedHit=new PlayerBlockUse.Hit(2,calcite.game.BlockPos.unpack(GATE.pack()),Hand.MAIN,PlayerBlockUse.Face.NORTH,
                    new Vec3(-3.5,64.5,-4),false);
            var other=new PlayerBlockUse.Interaction<Stack>(simulatedHit,author.player(),block(nativeRows,"initial"),null,null,false);
            require(author.owner.use(OTHER,other,author.player(),0).isEmpty(),"foreign actor cannot touch the gate or random source");
            verify(binding,author,nativeRows,70,PlayerBlockUse.Result.CONSUMED);
            var opened=author.last;
            require(author.owner.use(ACTOR,other,author.player(),0).isEmpty(),"stale closed gate snapshot cannot close the open gate");
            author.yaw=180;
            author.clear=false;
            verify(binding,author,nativeRows,71,PlayerBlockUse.Result.PASS);
            equal(lighting.blockState(GATE),block(nativeRows,"edit-70"));
            equal(author.last,opened);
            author.clear=true;
            verify(binding,author,nativeRows,71,PlayerBlockUse.Result.CONSUMED);
            author.yaw=90;
            verify(binding,author,nativeRows,72,PlayerBlockUse.Result.CONSUMED);
            verify(binding,author,nativeRows,73,PlayerBlockUse.Result.PASS); // off hand
            author.feet=new Vec3(-6.2,64,-5.6);
            verify(binding,author,nativeRows,74,PlayerBlockUse.Result.PASS); // powered
            author.feet=new Vec3(-2.2,64,-6.0);
            verify(binding,author,nativeRows,75,PlayerBlockUse.Result.PASS); // neighbor complexity
            author.feet=new Vec3(-1.5,64,-1.5);
            require(author.owner.select(2),"ordinary selected paper");
            verify(binding,author,nativeRows,76,PlayerBlockUse.Result.PASS); // nonempty hands
            require(author.owner.select(5),"return to persisted empty selection");
            author.feet=new Vec3(-11.5,64,-11.5);
            author.frames.clear();
            equal(binding.receive(hex(nativeRows,"use-76")),PlayerBlockUse.Result.OUT_OF_REACH);
            author.flushAck();
            equal(author.frames.size(),1);
            bytes(author.frames.getFirst(),hex(nativeRows,"ack-76"),"far gate cannot affect blocks but still acknowledges");
            equal(author.edits.size(),3);
            equal(inv.selected(2).count(),1);
            equal(lighting.blockState(POWERED),block(nativeRows,"powered"));
            equal(lighting.blockState(CROWDED),block(nativeRows,"crowded"));
            bytes(Files.readAllBytes(current),saveBefore,"empty-gate use does not rewrite player saves");
            bytes(feed.read(CENTER).orElseThrow().encode(),chunkBefore,"gate use does not implicitly write blocks");
            save(folder,lighting.prepareSave());
            var reopened=SavedLightingWorld.open(feed,CENTER).orElseThrow();
            equal(reopened.blockState(GATE),block(nativeRows,"edit-72"));
            equal(reopened.blockState(POWERED),block(nativeRows,"powered"));
            equal(reopened.blockState(CROWDED),block(nativeRows,"crowded"));
        }
    }

    private static void verify(PlayBlockUseBinding<Stack,Void> binding,Handler world,Map<String,String> nativeRows,
                               int seq,PlayerBlockUse.Result wanted)throws Exception{
        world.frames.clear();
        equal(binding.receive(hex(nativeRows,"use-"+seq)),wanted);
        world.flushAck();
        if(wanted==PlayerBlockUse.Result.CONSUMED){
            equal(world.frames.size(),4);
            bytes(world.frames.get(0),hex(nativeRows,"edit-"+seq),"authoritative gate edit "+seq);
            bytes(world.frames.get(1),hex(nativeRows,"edit-"+seq),"same gate restatement "+seq);
            bytes(world.frames.get(2),hex(nativeRows,"neighbor"),"unchanged hit neighbor "+seq);
            var effect=world.last;
            byte[] feedback=ByteBuffer.allocate(12).putFloat(effect.sound().volume()).putFloat(effect.sound().pitch())
                    .putInt(effect.sound().excludedEntity()).array();
            bytes(feedback,hex(nativeRows,"feedback-"+seq),"native predicted sound payload "+seq);
            equal(effect.sound().name(),nativeRows.get("sound-"+seq));
            equal(effect.event().name(),nativeRows.get("event-"+seq));
            equal(effect.event().actor(),ACTOR);
        }else{
            equal(world.frames.size(),3);
            String unchanged=switch(seq){case 71->"edit-70";case 74->"powered";case 75->"crowded";default->"edit-72";};
            bytes(world.frames.getFirst(),hex(nativeRows,unchanged),"denied gate returns only its actual state");
        }
        bytes(world.frames.getLast(),hex(nativeRows,"ack-"+seq),"native sequence acknowledgment "+seq);
    }

    private static final class Handler implements PlayerBlockUse.World<Stack,Void>{
        final SavedLightingWorld light;
        final SavedOakGateUse owner;
        final List<byte[]> frames=new ArrayList<>();
        final List<SavedOakGateUse.Toggle> edits=new ArrayList<>();
        SavedOakGateUse.Toggle last;
        Vec3 feet=new Vec3(-1.5,64,-1.5);
        float yaw;
        int ack=-1;
        boolean clear=true;
        Handler(SavedLightingWorld light,calcite.game.PlayerInventory<Stack> inv,int selected){
            this.light=light;
            owner=new SavedOakGateUse(light,ACTOR,91,2,inv,selected,Set.of(GATE,POWERED,CROWDED),ignored->clear,new Random(79));
        }
        public PlayerBlockUse.View player(){return new PlayerBlockUse.View(2,true,feet,PlayerPose.STANDING,1f,4.5,Mode.SURVIVAL,false,false,false);}
        public Stack held(Hand hand){return owner.held(hand);}
        public OptionalInt blockAt(int dim,calcite.game.BlockPos at){
            var p=BlockPos.unpack(at.pack());
            return dim==2&&p.chunk().equals(CENTER)&&p.y()>=0&&p.y()<=255?OptionalInt.of(light.blockState(p)):OptionalInt.empty();
        }
        public int minimumY(int dim){return 0;}
        public int maximumY(int dim){return 255;}
        public String itemId(Stack item){return StockItemData.name(item.item());}
        public Void preparePlacement(PlayerBlockUse.Interaction<Stack> click){return null;}
        public BlockResult useWithItem(PlayerBlockUse.Interaction<Stack> click,Void ignored,PlayerBlockUse.Effects<Stack> effect){return BlockResult.EMPTY;}
        public BlockResult useWithoutItem(PlayerBlockUse.Interaction<Stack> click,Void ignored,PlayerBlockUse.Effects<Stack> effect){
            var accepted=owner.use(ACTOR,click,player(),yaw);
            if(accepted.isEmpty())return BlockResult.REFUSED;
            last=accepted.get();edits.add(last);
            frames.add(PlayBlockActionPackets.writeResponse(last.edit().block()));
            return BlockResult.DONE;
        }
        public boolean useItem(PlayerBlockUse.Interaction<Stack> click,Void ignored,PlayerBlockUse.Effects<Stack> effect){return false;}
        public void sendBlockIn(int dim,calcite.game.BlockPos at){blockAt(dim,at).ifPresent(state->frames.add(PlayDiggingBinding.blockUpdate(at,state)));}
        public void acknowledge(int sequence){ack=Math.max(ack,sequence);}
        void flushAck(){require(ack>=0,"one pending sequence");frames.add(PlayDiggingBinding.ack(ack));ack=-1;}
    }

    private static void seed(Path folder,Map<String,String> nativeRows)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        try(var region=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var supports=doc.section(3).orElseThrow();
            var floor=supports.palette(RuntimePalette.Kind.BLOCK_STATES,registry).orElseThrow();
            var gates=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            for(var p:List.of(GATE,POWERED,CROWDED))floor.set(p.x()&15,15,p.z()&15,1);
            gates.set(GATE.x()&15,0,GATE.z()&15,block(nativeRows,"initial"));
            gates.set(POWERED.x()&15,0,POWERED.z()&15,block(nativeRows,"powered"));
            gates.set(CROWDED.x()&15,0,CROWDED.z()&15,block(nativeRows,"crowded"));
            gates.set((CROWDED.x()+1)&15,0,CROWDED.z()&15,1); // adjacent complexity outside route
            doc.withSection(supports.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,floor))
                    .withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,gates))
                    .writeTo(region,AnvilCompression.DEFLATE,82);
        }
    }
    private static void save(Path folder,SavedWorldWritePlan plan)throws Exception{
        var handles=new HashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try{
            for(var chunk:plan.chunks()){
                var r=SavedWorldWritePlan.Region.containing(chunk);
                if(!handles.containsKey(r))handles.put(r,AnvilRegionFile.open(folder,r.x(),r.z(),false));
            }
            plan.writeTo(handles,AnvilCompression.DEFLATE,83);
        }finally{for(var handle:handles.values())handle.close();}
    }
    private static int block(Map<String,String> rows,String name)throws Exception{
        return ((PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(hex(rows,name))).stateId();
    }
    private static byte[] hex(Map<String,String> rows,String name){return HexFormat.of().parseHex(Objects.requireNonNull(rows.get(name)));}
    private static Map<String,String> load(String source)throws Exception{
        var rows=new LinkedHashMap<String,String>();
        var read=SavedOakGateUseTest.class.getResourceAsStream("/calcite/world/saved-oak-gate-"+source+"-26.4.1.tsv");
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(read),StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){
                if(line.startsWith("#"))continue;
                var f=line.split("\t",-1);
                require(f.length==2&&rows.putIfAbsent(f[0],f[1])==null,"unique native gate row");
            }
        }
        equal(rows.size(),30);
        return rows;
    }
}
