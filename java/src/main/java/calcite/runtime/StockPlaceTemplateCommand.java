package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;
import static calcite.runtime.StockCommandFeedback.*;

/** Stock CAL-478 place template on the held authoritative block owner. */
public final class StockPlaceTemplateCommand {
    private StockPlaceTemplateCommand(){}
    public static boolean available(PreparedCohortService.TicketedWorld world,String dim){
        if(world==null||!world.stockTemplateAvailable())return false;
        try{return world.liveHooks(dim).isPresent();}catch(IOException|IllegalArgumentException unavailable){return false;}
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
           PreparedCohortService.Player source,PreparedCohortService.TicketedWorld world,
           PreparedCohortService.CommandAccess access)throws IOException{
        if(permission<2||permission>4||!command.startsWith("place template ")||!available(world,source.dimension())
                ||!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();in.take();
        try{
            String id=ConfigurationPackets.id(in.take());
            if(!StockTemplatePlacement.NAMES.contains(id))return reply(true,true,"commands.place.template.invalid",text(id));
            var p=source.motion().position();
            BlockPos at=in.more()?in.position(source):new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));
            int rotation=in.more()?List.of("none","clockwise_90","180","counterclockwise_90").indexOf(in.take()):0;
            int mirror=in.more()?List.of("none","left_right","front_back").indexOf(in.take()):0;
            float integrity=in.more()?Float.parseFloat(in.take()):1;
            int seed=in.more()?Integer.parseInt(in.take()):0;
            boolean strict=in.more()&&in.take().equals("strict");
            if(in.more()||rotation<0||mirror<0||Math.abs((long)at.x())>=29999968||Math.abs((long)at.z())>=29999968)
                return reply(true,true,"commands.place.template.failed");
            var candidate=world.stockTemplatePlan(id,at,rotation,mirror,integrity,seed);
            if(candidate.isEmpty())return reply(true,true,"commands.place.template.failed");
            var plan=candidate.orElseThrow();var level=world.level(source.dimension());var hooks=world.liveHooks(source.dimension()).orElseThrow();
            var live=hooks.world();live.flush();
            // Native checks original inclusive extent plus transformed box. Java light edits also require their halo.
            for(int cx=(Math.min(at.x(),plan.minX())>>4)-1;cx<=(Math.max(at.x()+plan.sizeX(),plan.maxX())>>4)+1;cx++)
                for(int cz=(Math.min(at.z(),plan.minZ())>>4)-1;cz<=(Math.max(at.z()+plan.sizeZ(),plan.maxZ())>>4)+1;cz++)
                    if(level.editable(new ChunkPos(cx,cz)).isEmpty())return reply(true,true,"argument.pos.unloaded");
            var changed=new ArrayList<StockTemplatePlacement.Cell>();
            int[][] neighbors={{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
            // Prove all before-images and adjoining shapes before any write. No support-sensitive blocks or block entities.
            for(var cell:plan.cells()){
                var pos=cell.position();var old=live.state(pos);
                if(old.isEmpty())return reply(true,true,"argument.pos.unloaded");
                if(!StockTemplatePlacement.inert(old.getAsInt())||live.blockEntity(pos).isPresent())return reply(true,true,"commands.place.template.failed");
                for(var d:neighbors){
                    var adjacent=new BlockPos(pos.x()+d[0],pos.y()+d[1],pos.z()+d[2]);var state=live.state(adjacent);
                    if(state.isEmpty())return reply(true,true,"argument.pos.unloaded");
                    if(!StockTemplatePlacement.inert(state.getAsInt())||live.blockEntity(adjacent).isPresent())return reply(true,true,"commands.place.template.failed");
                }
                if(old.getAsInt()==cell.state())continue;
                var loaded=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
                if(!LiveChunkEditor.canReplace(loaded,new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),cell.state()))
                    return reply(true,true,"commands.place.template.failed");
                changed.add(cell);
            }
            for(var cell:changed)if(live.replace(cell.position(),cell.state(),2).isEmpty())
                throw new IOException("stock template edit lost held preflight");
            // Immediate shape updates above are inert by preflight; defer actual neighbors in native palette order.
            if(!strict)for(var cell:changed)hooks.blocks().templateNeighborUpdate(cell.position());
            if(!feedback)return Optional.of(List.of());
            var result=new TranslatableText("commands.place.template.success",Optional.empty(),List.of(
                    text(id),number(at.x()),number(at.y()),number(at.z()))).toNbt();
            var admin=new TranslatableText("chat.type.admin",Optional.empty(),List.of(text(source.name()),new TranslatableText.Text(result))).toNbt();
            var fields=new LinkedHashMap<String,Tag>(admin.children());fields.put("color",new StringTag("gray"));fields.put("italic",new ByteTag((byte)1));
            access.notifyAdmins(source.id(),new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode());
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(result,false).encode()));
        }catch(IllegalArgumentException|ArithmeticException invalid){return Optional.empty();}
    }
}
