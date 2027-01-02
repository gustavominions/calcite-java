package calcite.runtime;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.IntUnaryOperator;
import java.util.zip.GZIPInputStream;

/** Native GroundPathNavigation's stock legacy isSolid and isAir surface projection. */
final class ResidentGroundNavigation {
    private static final int COUNT=37840;
    private static final byte[] FACTS=load();
    private ResidentGroundNavigation(){}
    private static byte[] load(){
        try(var raw=Objects.requireNonNull(ResidentGroundNavigation.class.getResourceAsStream(
                    "/calcite/world/resident-ground-navigation-26.4.1.b64"));
            var in=new GZIPInputStream(Base64.getMimeDecoder().wrap(raw))){
            byte[] bytes=in.readNBytes(COUNT+1);
            if(bytes.length!=COUNT||!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                    .equals("29010bc7b656b0d203c90f6bc79de041e456a18064167c6223245faa908fa665"))throw new IOException("invalid stock navigation state facts");
            return bytes;
        }catch(IOException|java.security.NoSuchAlgorithmException e){throw new ExceptionInInitializerError(e);}
    }
    static boolean legacySolid(int state){
        if(state<0||state>=COUNT)throw new IllegalArgumentException("unknown stock navigation state");
        return (FACTS[state]&1)!=0;
    }
    private static int facts(IntUnaryOperator stateAt,int y){
        int state=stateAt.applyAsInt(y);
        return state<0||state>=COUNT?-1:FACTS[state];
    }
    // Native surface_of: air goes down onto any non-air (not only solid);
    // if there is none below, go up to the first non-air, then out of solid.
    // null means an unproved state. The owner supplies native out-of-world air.
    static Integer surface(IntUnaryOperator stateAt,int y,int minY,int topY){
        int at=y,flags=facts(stateAt,y);
        if(flags<0)return null;
        if((flags&2)!=0){
            int down=y-1;
            while(down>=minY){
                flags=facts(stateAt,down);
                if(flags<0)return null;
                if((flags&2)==0)return down+1;
                down--;
            }
            int up=y+1;
            while(up<=topY){
                flags=facts(stateAt,up);
                if(flags<0)return null;
                if((flags&2)==0)break;
                up++;
            }
            at=up;
        }
        flags=facts(stateAt,at);
        if(flags<0)return null;
        if((flags&1)==0)return at;
        int up=at+1;
        while(up<=topY){
            flags=facts(stateAt,up);
            if(flags<0)return null;
            if((flags&1)==0)break;
            up++;
        }
        return up;
    }
}
