package calcite.world;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;

/** Shared decoder for the native feedback list; older A/B baseline used flat text. */
final class StockScoreListingFixture {
    private StockScoreListingFixture(){}
    static List<String> holderNames(Tag value){
        value=BlockSavedText.unwrap(value);
        if(value instanceof StringTag s)return List.of(s.value().split(", "));
        var compound=(CompoundTag)value;
        if(!new StringTag("").equals(compound.children().get("text")))throw new AssertionError(compound);
        var entries=((ListTag)compound.children().get("extra")).elements();
        var names=new ArrayList<String>((entries.size()+1)/2);
        for(int i=0;i<entries.size();i++){
            Tag item=BlockSavedText.unwrap(entries.get(i));
            if((i&1)==0)names.add(((StringTag)item).value());
            else{
                var separator=(CompoundTag)item;
                if(!new StringTag(", ").equals(separator.children().get("text"))||
                        !new StringTag("gray").equals(separator.children().get("color")))throw new AssertionError(item);
            }
        }
        return names;
    }
}
