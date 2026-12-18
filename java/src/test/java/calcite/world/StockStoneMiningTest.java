package calcite.world;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Mining;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayHeldInputBinding;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.game.PlayerDigging;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.StockPlayerSlots;
import calcite.runtime.StockStoneMining;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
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
import java.util.Set;
import java.util.UUID;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.StockInventoryTcpTest.bytes;
import static calcite.world.StockInventoryTcpTest.player;

public final class StockStoneMiningTest {
    private static final UUID MINER = new UUID(707,82);
    private static final UUID OTHER = new UUID(707,83);
    private static final BlockPos FIRST = new BlockPos(-2,64,-1);
    private static final BlockPos SECOND = new BlockPos(-3,64,-2);
    private static final ChunkPos CENTER = SavedWorldTcpAdmissionTest.CENTER;
    private static final Mining.Attributes ATTRIBUTES = new Mining.Attributes() {
        public double efficiency(){return 0;}
        public double breakSpeed(){return 1;}
        public double submergedSpeed(){return .2;}
    };

    public static void main(String[] args) throws Exception {
        var nativeBytes = read("native");
        var original = read("calcite");
        equal(List.copyOf(original.keySet()),List.copyOf(nativeBytes.keySet()));
        for (String key : original.keySet()) bytes(original.get(key),nativeBytes.get(key),"Calcite/official "+key);
        Path root = Files.createTempDirectory("authored-stock-stone-mining");
        try { replay(root,nativeBytes); }
        finally {
            try (var all=Files.walk(root)) {
                for (var path:all.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Stock stone mining: genuine Play dig progress, completion-selected tool wear, exact drop, full/closed no-loss, real Anvil/player save.");
    }

    private static void replay(Path root,Map<String,byte[]> nativeBytes) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root); // contains the first authored stone
        var folder=root.resolve("dimensions/fixture/deep/region");
        seedSecond(folder);
        var feed=SavedWorldTcpAdmissionTest.feed(root);
        byte[] originalAnvil=feed.read(CENTER).orElseThrow().encode();
        var inertPlayer=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var inventory=new ListTag(10,List.of(NbtCodec.readNetwork(nativeBytes.get("chosen-tool")),
                NbtCodec.readNetwork(nativeBytes.get("start-tool"))));
        inertPlayer.save(MINER, player(new CompoundTag(Map.of("Inventory",inventory)),"mining"));
        inertPlayer.save(OTHER, player(new CompoundTag(Map.of()),"untouched"));
        Path otherSave=root.resolve("players/data/"+OTHER+".dat");
        byte[] otherBefore=Files.readAllBytes(otherSave);
        var prior=inertPlayer.load(MINER).orElseThrow().data();
        var stock=StockPlayerSlots.restore(prior);
        var facts=Mining.Blocks.builtin();
        try (var trustedWorld=SavedWorldStart.open(root)) {
            require(trustedWorld.metadata().name().equals("Earlier world"),"authored world fixture");
            var light=SavedLightingWorld.open(feed,CENTER).orElseThrow();
            var port=new StockStoneMining(MINER,82,2,stock,4,light,facts,Set.of(FIRST,SECOND),1);
            var h=new Handler(port);
            var binding=new PlayDiggingBinding(new PlayerDigging(h,facts));
            require(!port.select(9)&&port.selected()==4,"invalid selection does not change current tool");
            var normalTool=port.tool();
            require(normalTool!=null,"pinned current iron pick");
            int stone=Objects.requireNonNull(port.cell(FIRST)).template();
            var prototypes=ScalarItemStacks.builtin();
            int limit=((NumberValue)prototypes.effective(stock.selected(4),Component.MAX_DAMAGE)).value();
            var metrics=ByteBuffer.allocate(20).putFloat(Mining.speed(normalTool,stone)).putFloat(facts.hardness(stone))
                    .putInt(Mining.damagePerBlock(normalTool).orElseThrow()).putInt(limit).putInt(
                            facts.needsTool(stone)&&facts.correctTool(stone,normalTool)?1:0).array();
            bytes(metrics,nativeBytes.get("metrics"),"stock tool/facts agreement");
            stock.setMenuSlot(37,new Stack(stock.selected(4).item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(limit-1)))));
            require(port.select(1)&&port.tool()==null,"unsupported last-use break needs its own event path");
            stock.setMenuSlot(37,null);
            require(port.select(4),"return to first prepared tool");
            var wrongOwner=new PlayerDigging.View(83,2,true,new Vec3(-.5,64,-.5),PlayerPose.STANDING,1f,4.5,
                    Mode.SURVIVAL,false,true,0);
            var foreign=new PlayerDigging.Target(wrongOwner,calcite.game.BlockPos.unpack(FIRST.pack()),
                    port.cell(FIRST),h.equipment(),true,false);
            require(port.commit(foreign).isEmpty()&&light.blockState(FIRST)==1&&port.drainDrops().isEmpty(),
                    "same-world foreign entity has no mining authority");

            binding.receive(nativeBytes.get("action-40"));
            bytes(h.frames.getFirst(),nativeBytes.get("start-stage"),"start uses native stone progress");
            binding.beginNetworkTick();
            bytes(h.frames.getLast(),nativeBytes.get("ack-40"),"initial sequence ACK");
            for(int i=0;i<4;i++) binding.tickGameMode();
            require(h.edits.isEmpty()&&light.blockState(FIRST)==1,"before native STOP threshold no speculative world commit");
            var heldBinding=new PlayHeldInputBinding<>(new PlayerHeldInput<>(h));
            heldBinding.receive(nativeBytes.get("selected"));
            require(port.selected()==2, "official held request switches to another real pickaxe after START");
            binding.tickGameMode();
            h.frames.clear();
            binding.receive(nativeBytes.get("action-41"));
            bytes(h.frames.get(0),nativeBytes.get("clear-stage"),"approved STOP clears mining overlay first");
            bytes(h.frames.get(1),nativeBytes.get("broke"),"approved authoritative stone-to-air edit");
            binding.beginNetworkTick();
            bytes(h.frames.getLast(),nativeBytes.get("ack-41"),"accepted STOP acknowledgment");
            equal(h.edits.size(),1);
            equal(light.blockState(FIRST),0);
            equal(damage(stock.selected(2)),8);
            equal(damage(stock.selected(4)),3);

            binding.receive(nativeBytes.get("action-42"));
            binding.beginNetworkTick();
            bytes(h.frames.getLast(),nativeBytes.get("ack-42"),"second stone acknowledged");
            for(int i=0;i<5;i++) binding.tickGameMode();
            h.frames.clear();
            binding.receive(nativeBytes.get("action-43"));
            bytes(h.frames.getLast(),nativeBytes.get("unchanged"),"full drop handoff repairs original stone without removal");
            binding.beginNetworkTick();
            bytes(h.frames.getLast(),nativeBytes.get("ack-43"),"bounded refusal still a valid input sequence");
            equal(h.edits.size(),1);
            equal(damage(stock.selected(2)),8);
            equal(light.blockState(SECOND),1);
            port.closeForBreaks();
            var drops=port.drainDrops();
            equal(drops.size(),1);
            equal(drops.getFirst().miner(),MINER);
            equal(drops.getFirst().source(),FIRST);
            bytes(NbtCodec.writeNetwork(drops.getFirst().item()),nativeBytes.get("drop"),"exact new cobblestone stock receipt");
            require(port.commit(h.lastAttempt).isEmpty()&&port.drainDrops().isEmpty()&&light.blockState(SECOND)==1,
                    "closed owner remains deny-only after draining");
            equal(damage(stock.selected(2)),8);

            var saved=StockPlayerSlots.write(prior,stock,port.selected());
            var tagged=new LinkedHashMap<>(saved.children());
            tagged.put("SelectedItemSlot",new IntTag(port.selected()));
            inertPlayer.save(MINER,new CompoundTag(tagged));
            var reloaded=inertPlayer.load(MINER).orElseThrow().data();
            equal(reloaded.children().get("SelectedItemSlot"),new IntTag(2));
            equal(reloaded.children().get("playerGameType"),new IntTag(0));
            var rows=(ListTag)reloaded.children().get("Inventory");
            equal(rows.elements().size(),2);
            for(Tag data : rows.elements()){
                var row=(CompoundTag)data;
                int physical=((ByteTag)row.children().get("Slot")).value();
                bytes(NbtCodec.writeNetwork(row),nativeBytes.get(physical==2?"worn-tool":"start-tool"),
                        "saved physical tool "+physical+" agrees with official wear/witness");
            }
            bytes(Files.readAllBytes(otherSave),otherBefore,"another synthetic save remains untouched");
            bytes(feed.read(CENTER).orElseThrow().encode(),originalAnvil,"ordinary owner doesn't implicitly save the world");
            save(folder,light.prepareSave());
            var reopened=SavedLightingWorld.open(feed,CENTER).orElseThrow();
            equal(reopened.blockState(FIRST),0);
            equal(reopened.blockState(SECOND),1);
        }
    }

    private static int damage(Stack stack){
        return ((NumberValue)ScalarItemStacks.builtin().effective(stack,Component.DAMAGE)).value();
    }

    private static final class Handler implements PlayerDigging.World, PlayerHeldInput.World<Void> {
        final ArrayList<byte[]> frames=new ArrayList<>();
        final ArrayList<SavedLightingWorld.Edit> edits=new ArrayList<>();
        final StockStoneMining owner;
        PlayerDigging.Target lastAttempt;
        Handler(StockStoneMining owner){this.owner=owner;}
        public int selectedSlot(){return owner.selected();}
        public void selectSlot(int slot){require(owner.select(slot),"verified hotbar selection failed");}
        public void advanceHandEpoch(){}
        public Hand usedItemHand(){return Hand.MAIN;}
        public void stopUsing(){}
        public boolean clientLoaded(){return true;}
        public void rememberInput(int flags){}
        public boolean sneaking(){return false;}
        public void setSneaking(boolean state){}
        public void acted(){}
        public void resetAttackStrength(){}
        public int entityId(){return 82;}
        public Void markedHeld(Hand hand){return null;}
        public Tag animationComponent(Hand hand,String key){return null;}
        public void sendHeldSlot(int slot){throw new AssertionError("unrequested held correction");}
        public void sendSwing(int entity,Hand hand,PlayerHeldInput.Animation animation,boolean self){
            throw new AssertionError("selection cannot start a swing");
        }
        public PlayerDigging.View player(){
            return new PlayerDigging.View(82,2,true,new Vec3(-.5,64,-.5),PlayerPose.STANDING,1f,4.5,
                    Mode.SURVIVAL,false,true,0);
        }
        public PlayerDigging.Equipment equipment(){
            return new PlayerDigging.Equipment(true,owner.tool(),ATTRIBUTES,false,true,-1,-1,false);
        }
        public PlayerDigging.Cell state(int dim,calcite.game.BlockPos at){
            return dim==2?owner.cell(BlockPos.unpack(at.pack())):null;
        }
        public int maximumY(int dim){return 255;}
        public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target target){
            lastAttempt=target;
            var got=owner.commit(target);
            if(got.isEmpty())return PlayerDigging.BreakOutcome.NOT_BROKEN;
            var edit=got.get();
            edits.add(edit);
            frames.add(PlayBlockActionPackets.writeResponse(edit.block()));
            return PlayerDigging.BreakOutcome.BROKEN;
        }
        public void sendUpdate(PlayerDigging.View player,calcite.game.BlockPos at,int visible){
            frames.add(PlayDiggingBinding.blockUpdate(at,visible));
        }
        public void sendAck(PlayerDigging.View player,int sequence){frames.add(PlayDiggingBinding.ack(sequence));}
        public void broadcastDestruction(PlayerDigging.View player,calcite.game.BlockPos at,int stage){
            frames.add(PlayDiggingBinding.destruction(player.entity(),at,stage));
        }
    }

    private static void seedSecond(Path folder) throws Exception {
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        try (var region=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)) {
            var original=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var section=original.section(4).orElseThrow();
            var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            palette.set(SECOND.x()&15,SECOND.y()&15,SECOND.z()&15,1);
            original.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette))
                    .writeTo(region,AnvilCompression.DEFLATE,91);
        }
    }

    private static void save(Path folder,SavedWorldWritePlan plan)throws Exception{
        var handles=new HashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try {
            for(ChunkPos chunk:plan.chunks()){
                var r=SavedWorldWritePlan.Region.containing(chunk);
                if(!handles.containsKey(r))handles.put(r,AnvilRegionFile.open(folder,r.x(),r.z(),false));
            }
            plan.writeTo(handles,AnvilCompression.DEFLATE,92);
        } finally {
            for(var handle:handles.values()) handle.close();
        }
    }

    private static Map<String,byte[]> read(String source)throws Exception{
        var resource=StockStoneMiningTest.class.getResourceAsStream("/calcite/world/stock-stone-mining-"+source+"-26.4.1.tsv");
        var rows=new LinkedHashMap<String,byte[]>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                if(line.startsWith("#"))continue;
                var f=line.split("\t",-1);
                require(f.length==2&&rows.putIfAbsent(f[0],HexFormat.of().parseHex(f[1]))==null,"unique native stone mining vector");
            }
        }
        equal(rows.size(),18);
        return rows;
    }
}
