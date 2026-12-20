package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Stock command components sent to the command source. */
final class StockCommandFeedback {
    private StockCommandFeedback() {}
    static TranslatableText.Text text(String value){return new TranslatableText.Text(new StringTag(value));}
    static TranslatableText.Number number(int value){return new TranslatableText.Number(new IntTag(value));}
    static Optional<List<byte[]>> reply(boolean feedback,boolean failed,String key,TranslatableText.Argument... args)throws IOException {
        if(!feedback&&!failed)return Optional.of(List.of());
        Tag message=new TranslatableText(key,Optional.empty(),List.of(args)).toNbt();
        if(failed)message=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),
                "extra",new ListTag(10,List.of(message))));
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
    }
}
