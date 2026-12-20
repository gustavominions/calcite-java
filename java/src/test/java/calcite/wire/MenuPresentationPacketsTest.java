package calcite.wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.PlayContainerPackets.*;

public final class MenuPresentationPacketsTest {
    public static void main(String[] args)throws Exception{
        List<byte[]> original;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                MenuPresentationPacketsTest.class.getResourceAsStream("/wire/menu-presentation-779.hex")),StandardCharsets.US_ASCII))){
            original=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        var screens=List.of(new OpenScreen(7,13,new TranslatedTitle("container.crafting")),
                new OpenScreen(300,64,new LiteralTitle("Cobblestone 🧱")));
        var slots=List.of(new DataSlotUpdate(7,(short)0,(short)0),
                new DataSlotUpdate(300,(short)3,(short)700),
                new DataSlotUpdate(300,(short)1,(short)-1),
                new DataSlotUpdate(300,(short)0,Short.MIN_VALUE));
        var closes=List.of(0,1,2,300);
        equal(original.size(),screens.size()+slots.size()+closes.size());
        exact(PlayCraftingTablePackets.open(7),original.getFirst());
        for(int i=0;i<screens.size();i++){
            var bytes=original.get(i);
            equal(readOpenScreen(bytes),screens.get(i));
            exact(writeOpenScreen(screens.get(i)),bytes);
            invalidLengths(bytes,PlayContainerPackets::readOpenScreen);
            rejected(()->readDataSlot(bytes));
        }
        for(int i=0;i<slots.size();i++){
            var bytes=original.get(i+screens.size());
            equal(readDataSlot(bytes),slots.get(i));
            exact(writeDataSlot(slots.get(i)),bytes);
            invalidLengths(bytes,PlayContainerPackets::readDataSlot);
            rejected(()->readOpenScreen(bytes));
        }
        for(int i=0;i<closes.size();i++){
            var bytes=original.get(i+screens.size()+slots.size());
            int container=closes.get(i);
            equal(readClientboundClose(bytes),container);
            exact(writeClientboundClose(container),bytes);
            invalidLengths(bytes,PlayContainerPackets::readClientboundClose);
            rejected(()->readClose(bytes));
            rejected(()->readClientboundClose(writeClose(container)));
        }
        int openId=new PacketReader(original.getFirst()).varInt();
        var rich=new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag("container.crafting"),
                "extra",new NbtCodec.ListTag(8,List.of(new NbtCodec.StringTag("123")))));
        var unsupported=new PacketWriter().varInt(openId).varInt(7).varInt(13)
                .raw(NbtCodec.writeNetwork(rich)).toByteArray();
        rejected(()->readOpenScreen(unsupported));
        rejected(()->PlayCraftingTablePackets.open(101));
        System.out.println("Menu presentation: 10 exact native bodies, crafting screen, properties and server closes");
    }

    private static void invalidLengths(byte[] data,Reader reader)throws Exception{
        for(int n=0;n<data.length;n++){
            var cut=Arrays.copyOf(data,n);
            rejected(()->reader.read(cut));
        }
        rejected(()->reader.read(Arrays.copyOf(data,data.length+1)));
    }
    private static void rejected(Action action)throws Exception{
        try{action.run();throw new AssertionError("accepted invalid menu presentation");}
        catch(IOException expected){}
    }
    private static void equal(Object actual,Object expected){
        if(!actual.equals(expected))throw new AssertionError(actual+" != "+expected);
    }
    private static void exact(byte[] a,byte[] b){equal(HexFormat.of().formatHex(a),HexFormat.of().formatHex(b));}
    @FunctionalInterface private interface Action {void run()throws IOException;}
    @FunctionalInterface private interface Reader {void read(byte[] body)throws IOException;}
}
