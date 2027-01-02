package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.OptionalInt;
import java.util.function.Function;

/** Native digging.interact_ore: level draws for exposed faces, flags3 lighting. */
final class StockOreStep {
    private static final int STATES=37_840;
    private static final byte[] SOLID_RENDER=load();
    private static final Direction[] DIRECTIONS=Direction.values();
    private StockOreStep(){}
    private static byte[] load(){
        try(var in=StockOreStep.class.getResourceAsStream("/calcite/world/stock-solid-render-26.4.1.hex")){
            if(in==null)throw new IOException("missing pinned solid-render facts");
            var hex=in.readNBytes(STATES/4+2);
            if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(hex)).equals("bf4ca780f6454d62381f42e4d5155666bf49f4e73345b3cf9d74a3e62c36ac1c"))
                throw new IOException("stock solid-render receipt changed");
            var packed=HexFormat.of().parseHex(new String(hex,StandardCharsets.US_ASCII).strip());
            if(packed.length!=STATES/8)throw new IOException("solid-render state count");
            return packed;
        }catch(IOException|java.security.NoSuchAlgorithmException e){throw new ExceptionInInitializerError(e);}
    }
    static boolean solidRender(int state){
        if(state<0||state>=STATES)throw new IllegalArgumentException("unknown stock state");
        return (SOLID_RENDER[state>>>3]&(1<<(state&7)))!=0;
    }
    record Cut(int before,int after,int exposed){}
    static Cut observe(BlockPos at,int ore,Function<BlockPos,OptionalInt> read){
        if(!LiveRedstoneOreTick.handles(ore))return null;
        int mask=0;
        // Native DOWN, UP, NORTH, SOUTH, WEST, EAST. No speculative
        // level draw until all actual ordinary neighbors are available.
        for(var direction:DIRECTIONS){
            int state=read.apply(direction.move(at)).orElse(-1);
            if(state<0||state>=STATES)return null;
            if(!solidRender(state))mask|=1<<direction.ordinal();
        }
        return new Cut(ore,LiveRedstoneOreTick.lit(ore),mask);
    }
    static void draw(Cut cut,Runnable face){
        for(int mask=cut.exposed();mask!=0;mask&=mask-1)face.run();
    }
}
