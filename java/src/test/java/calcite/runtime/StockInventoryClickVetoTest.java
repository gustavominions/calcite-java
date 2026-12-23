package calcite.runtime;

import calcite.wire.*;
import calcite.wire.PlayContainerPackets.*;
import static calcite.wire.PlayContainerPackets.*;
import calcite.world.StockItemData;
import java.net.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public final class StockInventoryClickVetoTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final ScalarItemStacks.Stack STONE=new ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),5,List.of()),
            SHIELD=new ScalarItemStacks.Stack(StockItemData.id("minecraft:shield"),1,List.of()),
            DIAMOND=new ScalarItemStacks.Stack(StockItemData.id("minecraft:diamond"),1,List.of());
    static byte[] click(int id,int state,int slot)throws Exception{
        return PlayContainerPackets.writeClick(new Header(id,state,(short)slot,(byte)40,Input.SWAP.ordinal()),
                new Predictions(Map.of((short)slot,StockItemData.hashVisiblePlay(SHIELD)),HashedStack.EMPTY),
                new Bounds(ITEMS.itemCount(),ITEMS.componentCount()));
    }
    private static Cipher cipher(int mode)throws Exception{
        var c=Cipher.getInstance("AES/CFB8/NoPadding");byte[] key=new byte[16];Arrays.fill(key,(byte)7);
        c.init(mode,new SecretKeySpec(key,"AES"),new IvParameterSpec(key));return c;
    }
    private static void frame(TcpFrameCodec codec,java.io.OutputStream out,List<byte[]> frames)throws Exception{
        for(var b:frames)codec.write(out,b);
        out.flush();frames.clear();
    }
    public static void main(String[] args)throws Exception{
        var owner=new StockPlayInventoryOwner(null,0,()->true);owner.ingress().attach();
        owner.inventory().setMenuSlot(36,STONE);owner.inventory().setMenuSlot(45,SHIELD);
        var out=new ArrayList<byte[]>();var mode=new int[]{0};var calls=new int[]{0};var listens=new boolean[]{true};
        owner.withClickGate(()->listens[0],(h,slots,cursor)->{
            calls[0]++;
            if(mode[0]==3){
                // A container-zero veto; slot 36 is the first hotbar.
                check(h.container()==0&&slots.size()==46&&slots.get(36).equals(STONE),"zero snapshot");
                return true;
            }
            check(h.slot()==37&&h.button()==40&&slots.size()==46&&slots.get(37).equals(STONE)&&cursor==null,"table snapshot");
            try{
                slots.set(37,DIAMOND);throw new AssertionError("mutable event view");
            }catch(UnsupportedOperationException expected){}
            if(mode[0]==1){
                owner.inventory().setMenuSlot(45,DIAMOND);return true;
            }
            if(mode[0]==2){
                owner.receiveTable(CLOSE_ID,PlayContainerPackets.writeClose(h.container()),out::add);
                check(owner.openTable(()->true,out::add),"handler opens replacement");
                return false;
            }
            return true;
        });
        var codec=TcpFrameCodec.uncompressed();var loop=InetAddress.getLoopbackAddress();
        try(var server=new ServerSocket(0,1,loop);var client=new Socket(loop,server.getLocalPort());var peer=server.accept()){
            peer.setSoTimeout(3000);client.setSoTimeout(3000);
            var serverIn=new CipherInputStream(peer.getInputStream(),cipher(Cipher.DECRYPT_MODE));
            var serverOut=new CipherOutputStream(peer.getOutputStream(),cipher(Cipher.ENCRYPT_MODE));
            var clientIn=new CipherInputStream(client.getInputStream(),cipher(Cipher.DECRYPT_MODE));
            var clientOut=new CipherOutputStream(client.getOutputStream(),cipher(Cipher.ENCRYPT_MODE));
            check(owner.openTable(()->true,out::add),"open table");
            check(out.size()==2,"open packets");
            frame(codec,serverOut,out);codec.read(clientIn);
            var first=PlayContainerPackets.readContent(codec.read(clientIn),ITEMS.stockMapCodec());
            int id=first.container(),state=first.state();
            for(int i=0;i<=1;i++){
                mode[0]=i;codec.write(clientOut,click(id,state,37));clientOut.flush();
                var inbound=codec.read(serverIn);owner.receiveInventory(CLICK_ID,inbound,out::add);
                check(out.size()==2,"one content + one physical offhand");
                frame(codec,serverOut,out);
                var full=PlayContainerPackets.readContent(codec.read(clientIn),ITEMS.stockMapCodec());
                check(full.container()==id&&full.slots().get(37).equals(STONE),"cancelled content");
                state=full.state();
                var correction=new PacketReader(codec.read(clientIn));
                check(correction.varInt()==PlayStockInventoryReturns.UPDATE&&correction.varInt()==40,"physical offhand");
                check(ITEMS.stockMapCodec().read(correction).equals(i==0?SHIELD:DIAMOND),"actual hand after veto");correction.finish();
                check(owner.inventory().menuSlot(36).equals(STONE),"stock unchanged");
            }
            mode[0]=2;codec.write(clientOut,click(id,state,37));clientOut.flush();
            owner.receiveInventory(CLICK_ID,codec.read(serverIn),out::add);
            check(out.size()==3,"new open/content then own inventory correction");
            frame(codec,serverOut,out);codec.read(clientIn);
            var newMenu=PlayContainerPackets.readContent(codec.read(clientIn),ITEMS.stockMapCodec());
            check(newMenu.container()!=id&&newMenu.slots().get(37).equals(STONE),"not clicked in replacement menu");
            var own=PlayContainerPackets.readContent(codec.read(clientIn),ITEMS.stockMapCodec());
            check(own.container()==0&&own.slots().get(36).equals(STONE)&&own.slots().get(45).equals(DIAMOND),"own corrected after redirect");
            check(calls[0]==3,"three event calls");
            owner.receiveTable(CLOSE_ID,PlayContainerPackets.writeClose(newMenu.container()),out::add);
            mode[0]=3;codec.write(clientOut,click(0,own.state(),36));clientOut.flush();
            owner.receiveInventory(CLICK_ID,codec.read(serverIn),out::add);
            check(out.size()==1,"container zero full correction only");
            frame(codec,serverOut,out);
            var zero=PlayContainerPackets.readContent(codec.read(clientIn),ITEMS.stockMapCodec());
            check(zero.container()==0&&zero.slots().get(45).equals(DIAMOND),"ordinary veto restores off hand");
            listens[0]=false;codec.write(clientOut,click(0,zero.state(),36));clientOut.flush();
            owner.receiveInventory(CLICK_ID,codec.read(serverIn),out::add);
            check(calls[0]==4&&owner.inventory().menuSlot(45).equals(STONE)
                    &&owner.inventory().menuSlot(36).equals(DIAMOND),"unwatched click remains stock");
        }
        System.out.println("inventory click: 10 encrypted correction packets; veto, changed hand, redirect, container zero and ordinary SWAP");
    }
    private static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
}
