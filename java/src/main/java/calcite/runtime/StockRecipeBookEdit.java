package calcite.runtime;

import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayerRecipeBook;
import java.io.IOException;
import java.util.List;

/** Apply one stock recipe command on the owning player's lane. */
final class StockRecipeBookEdit {
    record Result(int changed,List<byte[]> packets) {}
    record Grant(List<String> changed,List<byte[]> packets) {
        Grant{changed=List.copyOf(changed);packets=List.copyOf(packets);}
    }
    private StockRecipeBookEdit() {}
    /** One furnace result grants its registered non-special recipes in owner order. */
    static Grant grantCooked(PlayerRecipeBook book,List<String> keys)throws IOException {
        var changed=new java.util.LinkedHashSet<String>();
        for(String key:keys)if(book.commandEligible(key)&&!book.knows(key))changed.add(key);
        var names=List.copyOf(changed);
        var packet=book.grant(names);
        return new Grant(names,packet.isPresent()?List.of(PlayRecipeBookPackets.writeAdd(packet.orElseThrow())):List.of());
    }
    static Result apply(PlayerRecipeBook book,boolean give,String key)throws IOException {
        if(!key.equals("*")&&!book.commandEligible(key))return new Result(-1,List.of());
        var keys=key.equals("*")?book.commandKeys():List.of(key);
        var changed=keys.stream().filter(k->book.knows(k)!=give).toList();
        if(changed.isEmpty())return new Result(0,List.of());
        if(give) {
            var packet=book.grant(changed);
            return new Result(changed.size(),packet.isPresent()?List.of(PlayRecipeBookPackets.writeAdd(packet.orElseThrow())):List.of());
        }
        var packet=book.remove(changed);
        return new Result(changed.size(),packet.isPresent()?List.of(PlayRecipeBookPackets.writeRemove(packet.orElseThrow())):List.of());
    }
}
