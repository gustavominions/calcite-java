package calcite.runtime;
import calcite.game.BlockPos;
import calcite.wire.*;
import java.util.*;
public class StockLocateCommandComponentTest {
    public static void main(String[] args)throws Exception{
        var f=new LocateSearchTape.Found(Optional.of(new BlockPos(304,0,480)),Optional.empty(),"minecraft:fortress",-1,false,true,OptionalLong.empty(),List.of(),List.of(),0,List.of(),List.of(),List.of());
        byte[] b=StockLocateCommand.response(new StockLocateCommand.Located(new BlockPos(415,64,415),f));
        byte[] nbt=NbtCodec.writeNetwork(PlayChatPresentation.decodeSystem(b).content());
        if(!HexFormat.of().formatHex(nbt).equals("0a090004776974680a0000000308000000126d696e6563726166743a666f72747265737300090004776974680a00000001090004776974680a00000003030000000001300008000000017e00030000000001e0000800097472616e736c6174650010636861742e636f6f7264696e61746573000a000b636c69636b5f6576656e74080006616374696f6e000f737567676573745f636f6d6d616e64080007636f6d6d616e6400102f747020407320333034207e2034383000080005636f6c6f720005677265656e0a000b686f7665725f6576656e74080006616374696f6e000973686f775f746578740a000576616c75650800097472616e736c6174650018636861742e636f6f7264696e617465732e746f6f6c74697000000800097472616e736c6174650014636861742e7371756172655f627261636b6574730003000000000080000800097472616e736c6174650021636f6d6d616e64732e6c6f636174652e7374727563747572652e7375636365737300"))throw new AssertionError("component differs from Calx");
        Set<String> names=Set.of("minecraft:fortress","minecraft:bastion_remnant");
        for(int level=0;level<=4;level++){
            var result=StockLocateCommand.requested("locate structure fortress",level,names);
            if(result.isPresent()!=(level>=2))throw new AssertionError("operator check");
        }
        for(String bad:List.of("locate structure village","locate structure #minecraft:fortress","locate biome fortress",
                "execute in minecraft:the_nether run locate structure fortress","locate structure fortress extra"))
            if(StockLocateCommand.requested(bad,4,names).isPresent())throw new AssertionError("bad scope "+bad);
        if(StockLocateCommand.requested("locate structure fortress",4,Set.of()).isPresent())throw new AssertionError("unverified registry");
        System.out.println("native component byte-identical; level 0/1 denied, 2–4 exact; tag/nested/extra/unverified refused");
    }
}
