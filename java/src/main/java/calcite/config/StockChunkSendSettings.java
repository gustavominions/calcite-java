package calcite.config;

import calcite.runtime.PlayerChunkView;
import java.util.Objects;

/** Native D242/D270/D272 sender settings, in the currently supported near-view transport. */
public final class StockChunkSendSettings {
    private StockChunkSendSettings(){}
    public static PlayerChunkView.Rate load(OrderedProperties properties){
        Objects.requireNonNull(properties);
        return new PlayerChunkView.Rate(Math.max(0,integer(properties,"chunk-send-cap",0)),
                decimal(properties,"chunk-send-multiplier",1f,.1f,100f),
                decimal(properties,"chunk-send-boost",4f,1f,64f),
                Math.clamp(integer(properties,"chunk-send-batches",8),1,8));
    }
    private static int integer(OrderedProperties p,String key,int fallback){
        String raw=p.get(key);if(raw!=null)try{return Integer.parseInt(raw.trim());}catch(NumberFormatException ignored){}
        return fallback;
    }
    private static float decimal(OrderedProperties p,String key,float fallback,float min,float max){
        String raw=p.get(key);
        if(raw!=null)try{
            float value=Float.parseFloat(raw);
            if(!Float.isNaN(value))return Math.clamp(value,min,max);
        }catch(NumberFormatException ignored){}
        return fallback;
    }
}
