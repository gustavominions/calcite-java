package calcite.runtime;

import calcite.game.BundleContents;
import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ProtocolException;
import calcite.world.StockItemData;
import java.net.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** Native CAL-446, CAL-748, CAL-768 and bounded strict selection through stock owner packets. */
public final class StockBundleSelectionTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Stack bundle(List<Stack> contents){
        return new Stack(StockItemData.id("minecraft:bundle"),1,List.of(new Change(Component.BUNDLE_CONTENTS,new BundleValue(contents))));
    }
    private static Stack sticks(int... maxima){
        var contents=new ArrayList<Stack>();
        for(int max:maxima)contents.add(new Stack(StockItemData.id("minecraft:stick"),1,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(max)))));
        return bundle(contents);
    }
    private static Cipher cipher(int mode)throws Exception{
        byte[] key=new byte[16];Arrays.fill(key,(byte)42);
        var cipher=Cipher.getInstance("AES/CFB8/NoPadding");
        cipher.init(mode,new SecretKeySpec(key,"AES"),new IvParameterSpec(key));return cipher;
    }
    private static final class Input {
        final StockPlayInventoryOwner owner;final java.io.InputStream inbound;final java.io.OutputStream outbound;
        final TcpFrameCodec codec=TcpFrameCodec.uncompressed();final ArrayList<byte[]> output=new ArrayList<>();
        Input(StockPlayInventoryOwner owner,Socket client,Socket peer)throws Exception{
            this.owner=owner;
            inbound=new CipherInputStream(peer.getInputStream(),cipher(Cipher.DECRYPT_MODE));
            outbound=new CipherOutputStream(client.getOutputStream(),cipher(Cipher.ENCRYPT_MODE));
        }
        void body(byte[] body)throws Exception{
            codec.write(outbound,body);outbound.flush();
            byte[] received=codec.read(inbound);
            int id=new PacketReader(received).varInt();
            owner.receiveInventory(id,received,output::add);
        }
        void select(int slot,int index)throws Exception{
            output.clear();
            body(PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(slot,index)));
            assert output.isEmpty():"selection sent immediate output";
        }
    }
    public static void main(String[] args)throws Exception{
        byte[] bytes=PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(1,-1));
        assert HexFormat.of().formatHex(bytes).equals("0301ffffffff0f") : HexFormat.of().formatHex(bytes);
        assert PlayContainerPackets.readBundleSelection(bytes).equals(new PlayContainerPackets.BundleSelection(1,-1));
        var owner=new StockPlayInventoryOwner(null,0,()->true);owner.ingress().attach();var inv=owner.inventory();
        Stack legal=bundle(List.of(item("stone",4),item("dirt",2)));
        inv.setMenuSlot(36,legal);inv.setMenuSlot(12,legal);inv.setMenuSlot(45,legal);inv.setMenuSlot(13,item("stick",1));
        owner.broadcastCommandInventory(ignored->{});
        var saved=StockPlayerSlots.write(new CompoundTag(Map.of()),inv,0);
        var hash=StockItemData.hashVisiblePlay(legal);long epoch=inv.handEpoch();
        var loop=InetAddress.getLoopbackAddress();
        try(var server=new ServerSocket(0,1,loop);var client=new Socket(loop,server.getLocalPort());var peer=server.accept()){
            peer.setSoTimeout(3000);
            var packets=new Input(owner,client,peer);
            packets.select(36,1);assert inv.bundlePick(36)==1 : "CAL-748";
            assert inv.handEpoch()==epoch&&inv.menuSlot(36)==legal;
            assert StockItemData.hashVisiblePlay(inv.menuSlot(36)).equals(hash);
            owner.broadcastCommandInventory(p->{throw new AssertionError("ephemeral pick changed wire state");});
            packets.select(36,1);assert inv.bundlePick(36)==-1;
            packets.select(36,0);assert inv.bundlePick(36)==0;
            packets.select(36,99);assert inv.bundlePick(36)==-1;
            packets.select(36,1);assert inv.bundlePick(36)==1;
            packets.select(36,-1);assert inv.bundlePick(36)==-1;
            packets.select(36,1);assert inv.bundlePick(36)==1;
            packets.select(-1,0);packets.select(46,0);packets.select(Integer.MAX_VALUE,0);packets.select(13,0);
            assert inv.bundlePick(36)==1&&inv.bundlePick(13)==-1&&inv.handEpoch()==epoch;
            try{
                packets.body(Arrays.copyOf(bytes,bytes.length-1));throw new AssertionError("truncated selection");
            }catch(ProtocolException expected){assert inv.bundlePick(36)==1;}
            try{
                packets.body(Arrays.copyOf(bytes,bytes.length+1));throw new AssertionError("trailing byte");
            }catch(ProtocolException expected){assert inv.bundlePick(36)==1;}
            assert StockPlayerSlots.write(new CompoundTag(Map.of()),inv,0).equals(saved);
            assert StockPlayerSlots.restore(saved).bundlePick(36)==-1:"pick is ephemeral";
            packets.select(45,1);assert inv.bundlePick(45)==1;
            inv.setMenuSlot(1,legal);packets.select(1,1);
            var cut=owner.readCommandCopy(500).orElseThrow();
            assert cut.stack().equals(legal)&&cut.index()==1:"CAL-1466 crafting source";
            var recipient=new StockPlayInventoryOwner(null,0,()->true);recipient.ingress().attach();
            var copyFrames=new ArrayList<byte[]>();
            assert recipient.replaceCommandCopy(0,cut,copyFrames::add)&&copyFrames.size()==1;
            assert recipient.inventory().bundlePick(36)==1;
            inv.setMenuSlot(1,null);
            assert owner.openTable(()->true,packets.output::add);
            // A player's inventory slot 12 is table slot 13; hotbar first is 37.
            packets.select(13,1);assert inv.bundlePick(12)==1;
            packets.select(37,1);assert inv.bundlePick(36)==-1;
            packets.select(46,1);assert inv.bundlePick(45)==1:"no invisible offhand";
            packets.select(45,1);assert inv.bundlePick(44)==-1:"empty hotbar slot";
            packets.select(0,1);assert inv.bundlePick(12)==1:"external result refused";
            owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
            assert inv.bundlePick(12)==1&&inv.bundlePick(45)==1;
            // The two exact native bundle_weight.calx vectors: only the sum of the
            // five-prime contents is invalid. Adding a bundle's extra sixteenth is
            // irrelevant to the second vector when selecting one of its own items.
            var five=sticks(97,89,83,79,73);var thrown=sticks(97,89,83,79,3);
            var weights=new BundleContents(ITEMS);
            assert weights.contentWeight(weights.contents(five)).isEmpty();
            assert weights.contentWeight(weights.contents(thrown)).isPresent();
            inv.setMenuSlot(38,five);inv.setMenuSlot(39,thrown);
            owner.broadcastCommandInventory(ignored->{});
            packets.select(38,1);assert inv.bundlePick(38)==-1&&inv.menuSlot(38).equals(item("bundle",1));
            packets.select(39,1);assert inv.bundlePick(39)==1&&inv.menuSlot(39)==thrown;
            var frames=new ArrayList<byte[]>();owner.broadcastCommandInventory(frames::add);
            assert frames.size()==1;
            var repair=PlayContainerPackets.readSlot(frames.getFirst(),ITEMS.stockMapCodec());
            assert repair.slot()==38&&repair.stack().equals(item("bundle",1));
            // Older native saved template may be present with count 99 > 64;
            // strict selection must leave both contents and prior pick alone.
            var malformed=bundle(List.of(item("stone",99),item("dirt",2)));
            inv.setMenuSlot(10,malformed);packets.select(10,1);
            assert inv.menuSlot(10)==malformed&&inv.bundlePick(10)==-1;
            inv.setMenuSlot(36,legal);assert inv.bundlePick(36)==-1:"equal replacement clears pick";
        }
        System.out.println("bundle selections: encrypted 779 input, CAL-446/748 toggles, CAL-768 exact weighted vectors, CAL-1243 no mutation, table slots, copied mark and saved exclusion");
    }
}
