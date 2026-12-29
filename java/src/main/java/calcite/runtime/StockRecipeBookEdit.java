package calcite.runtime;

import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayerRecipeBook;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Apply original recipe book commands/awards on the owning player's lane. */
final class StockRecipeBookEdit {
    /** Native command result counts displays, not recipe identities. */
    record Result(int changed,List<byte[]> packets) {}
    record Grant(List<String> changed,int displays,List<byte[]> packets) {
        Grant{changed=List.copyOf(changed);packets=List.copyOf(packets);}
    }
    private StockRecipeBookEdit() {}
    static Grant grantCooked(PlayerRecipeBook book,List<String> keys)throws IOException {
        return grantCooked(book,keys,ignored->{});
    }
    /** Native add_recipes learns each row before triggering its advancement.
     * Any nested reward reaches the same book before the next row. */
    static Grant grantCooked(PlayerRecipeBook book,List<String> keys,Consumer<String> learned)throws IOException {
        var changed=new ArrayList<String>();
        var packet=book.grant(keys,key->{changed.add(key);learned.accept(key);});
        if(packet.isEmpty())return new Grant(changed,0,List.of());
        var add=packet.orElseThrow();
        return new Grant(changed,add.entries().size(),List.of(PlayRecipeBookPackets.writeAdd(add)));
    }
    static Result apply(PlayerRecipeBook book,boolean give,String key,Consumer<String> learned)throws IOException {
        if(!key.equals("*")&&!book.commandEligible(key))return new Result(-1,List.of());
        var keys=key.equals("*")?book.wildcardKeys():List.of(key);
        if(give) {
            var grant=grantCooked(book,keys,learned);
            return new Result(grant.displays(),grant.packets());
        }
        var packet=book.remove(keys);
        if(packet.isEmpty())return new Result(0,List.of());
        var remove=packet.orElseThrow();
        return new Result(remove.displays().size(),List.of(PlayRecipeBookPackets.writeRemove(remove)));
    }
}
