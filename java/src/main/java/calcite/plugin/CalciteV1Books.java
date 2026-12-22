package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PlayBookPresentation;
import calcite.world.StockItemData;
import java.io.IOException;

/** read_stack for the supported stock written-book presentation codecs. */
final class CalciteV1Books {
    private CalciteV1Books(){}
    static final int MAX=1_048_576;
    record Result(int status,PlayBookPresentation book,int charge) {}
    private static Result fail(int status){return new Result(status,null,0);}
    static Result read(byte[] bytes){
        if(bytes.length==0||bytes.length>MAX)return fail(-1);
        NbtCodec.Tag raw;
        try{raw=NbtCodec.readNetwork(bytes,NbtCodec.DEFAULT_LIMITS,2_097_152);}
        catch(IOException invalid){return fail(-14);}
        if(!(raw instanceof NbtCodec.CompoundTag compound))return fail(-1);
        if(compound.children().get("components") instanceof NbtCodec.CompoundTag patch){
            var component=patch.children().getOrDefault("minecraft:written_book_content",patch.children().get("written_book_content"));
            if(component instanceof NbtCodec.CompoundTag content && content.children().get("author") instanceof NbtCodec.StringTag author
                    && author.value().length()>32767)return fail(-1);
        }
        var result=StockItemData.fromSavedPlay(compound);
        if(result.status()==StockItemData.Read.DecodedStatus.UNSUPPORTED)return fail(CalciteV1.UNSUPPORTED);
        if(result.status()!=StockItemData.Read.DecodedStatus.OK||result.stack()==null)return fail(-1);
        try{
            var book=new PlayBookPresentation(result.stack());
            var saved=StockItemData.toSavedPlay(result.stack());
            if(saved==null)return fail(-1);
            int charge=Math.max(bytes.length,Math.max(book.size(),NbtCodec.writeNetwork(saved).length));
            return charge>MAX?fail(-1):new Result(0,book,charge);
        }catch(IOException invalid){return fail(-1);}
    }
}
