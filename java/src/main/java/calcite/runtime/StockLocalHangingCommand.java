package calcite.runtime;

import calcite.game.BlockPos;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/** One native data-modify cut, exposed only through the trusted
 * local held stdin owner. Not the player, scheduled or guest dispatcher.
 * No entity selector, NBT merge, arbitrary path or realm is accepted. */
public final class StockLocalHangingCommand {
    private static final Pattern EXACT=Pattern.compile("data modify entity ([0-9a-fA-F-]{36}) block_pos set value \\[I;(-?[0-9]{1,10}),(-?[0-9]{1,10}),(-?[0-9]{1,10})\\]");
    private record Move(UUID uuid,BlockPos at){}
    private StockLocalHangingCommand(){}
    private static Move parse(String command){
        var m=EXACT.matcher(command);
        if(!m.matches())return null;
        try{
            var uuid=UUID.fromString(m.group(1));
            if(!uuid.toString().equalsIgnoreCase(m.group(1)))return null;
            return new Move(uuid,new BlockPos(Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)),Integer.parseInt(m.group(4))));
        }catch(IllegalArgumentException invalid){return null;}
    }
    public static boolean accepts(String command){return parse(command)!=null;}
    public static boolean execute(String command,PreparedCohortService.TicketedWorld world)throws IOException{
        var move=parse(command);if(move==null)return false;
        String dimension="minecraft:overworld";
        var items=world.liveItems(dimension).orElse(null);
        if(items==null||!items.moveHeldStockHanging(move.uuid,move.at))return false;
        // The same actual world sidecar/journal fence used by ordinary
        // entity transfers owns the cross-column before-images and save.
        world.flushItemTransfers(dimension);
        return true;
    }
}
