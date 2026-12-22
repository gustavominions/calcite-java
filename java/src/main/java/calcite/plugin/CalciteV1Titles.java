package calcite.plugin;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.Set;

final class CalciteV1Titles {
    private CalciteV1Titles() {}
    record Part(int status,Tag tag,int bytes) {}
    private static final int WIRE=1_048_576;
    private static final Limits LIMIT=new Limits(64,65_536,WIRE,WIRE);
    private static final Set<String> FIELDS=Set.of("","type","text","translate","fallback","with","keybind",
            "extra","color","bold","italic","underlined","strikethrough","obfuscated","insertion");

    static Part read(byte[] input){
        if(input.length==0)return new Part(0,null,0);
        if(input.length>WIRE)return new Part(-1,null,0);
        final Tag raw;
        try{raw=NbtCodec.readNetwork(input,LIMIT,2_097_152);}
        catch(IOException malformed){return new Part(-14,null,0);}
        // Don't pass a registry-dependent hover item, dialog or selector through unvalidated.
        if(!passive(raw,0,new int[]{512})||!(raw instanceof StringTag)&&input.length>65536)return new Part(CalciteV1.UNSUPPORTED,null,0);
        try{
            var normalized=BlockSavedText.read(raw);
            var tag=normalized.tag();
            if(normalized.error()!=null||tag==null)return new Part(-1,null,0);
            int bytes=NbtCodec.writeNetwork(tag).length;
            return bytes>WIRE?new Part(-1,null,0):new Part(0,tag,Math.max(bytes,input.length));
        }catch(UnsupportedOperationException unsupported){return new Part(CalciteV1.UNSUPPORTED,null,0);}
        catch(IOException invalid){return new Part(-1,null,0);}
    }

    private static boolean passive(Tag t,int depth,int[] left){
        if(depth>16||--left[0]<0)return false;
        if(t instanceof CompoundTag c){
            for(var field:c.children().entrySet())if(!FIELDS.contains(field.getKey())||!passive(field.getValue(),depth+1,left))return false;
        }else if(t instanceof ListTag list){
            for(var item:list.elements())if(!passive(item,depth+1,left))return false;
        }else if(t.type()>8)return false;
        return true;
    }
}
