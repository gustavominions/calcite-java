package calcite.wire;

import calcite.world.BlockPos;
import calcite.world.ChunkPos;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import static calcite.wire.PlayWorldPackets.*;

public final class WorldViewPacketsTest {
    public static void main(String[] args)throws Exception{
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                WorldViewPacketsTest.class.getResourceAsStream("/wire/world-view-779.hex")),StandardCharsets.US_ASCII))){
            var nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
            var transients=List.of(new TransientBlock(new BlockPos(0,63,0),1),
                    new TransientBlock(new BlockPos(-11,-64,4105),65536),
                    new TransientBlock(new BlockPos(33554431,-2048,-33554432),200000));
            var forgotten=List.of(new ChunkPos(0,0),new ChunkPos(-6432,1973),
                    new ChunkPos(Integer.MAX_VALUE,Integer.MIN_VALUE));
            equal(nativeBodies.size(),transients.size()+forgotten.size());
            for(int i=0;i<transients.size();i++){
                var wire=nativeBodies.get(i);
                var packet=transients.get(i);
                exact(writeTransientBlock(packet),wire);
                equal(readTransientBlock(wire),packet);
                invalidLengths(wire,PlayWorldPackets::readTransientBlock);
                rejected(()->readForgetChunk(wire));
            }
            for(int i=0;i<forgotten.size();i++){
                var wire=nativeBodies.get(i+transients.size());
                var pos=forgotten.get(i);
                exact(writeForgetChunk(pos),wire);
                equal(readForgetChunk(wire),pos);
                invalidLengths(wire,PlayWorldPackets::readForgetChunk);
                rejected(()->readTransientBlock(wire));
            }
            byte[] negative=new PacketWriter().u8(nativeBodies.getFirst()[0]).i64(0).varInt(-1).toByteArray();
            rejected(()->readTransientBlock(negative));
            try{
                new TransientBlock(new BlockPos(0,0,0),-1);
                throw new AssertionError("accepted negative transient state");
            }catch(IllegalArgumentException expected){}
        }
        System.out.println("World view: 6 exact native bodies, signed positions, wide state IDs and malformed input rejection");
    }

    private static void invalidLengths(byte[] wire,Reader reader)throws Exception{
        for(int n=0;n<wire.length;n++){
            var cut=Arrays.copyOf(wire,n);
            rejected(()->reader.read(cut));
        }
        rejected(()->reader.read(Arrays.copyOf(wire,wire.length+1)));
    }
    private static void rejected(Action action)throws Exception{
        try{action.run();throw new AssertionError("accepted malformed world view packet");}
        catch(ProtocolException expected){}
    }
    private static void equal(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
    private static void exact(byte[] a,byte[] b){
        if(!Arrays.equals(a,b))throw new AssertionError(HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    @FunctionalInterface private interface Action {void run()throws Exception;}
    @FunctionalInterface private interface Reader {void read(byte[] bytes)throws Exception;}
}
