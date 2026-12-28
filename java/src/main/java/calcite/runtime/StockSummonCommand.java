package calcite.runtime;

// Native CAL-165 summon_command: bounded ordinary farm no-NBT path.
import calcite.command.CommandLocalCoordinates;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.StockFarmSpawn;
import java.io.IOException;
import java.util.*;
import static calcite.runtime.StockCommandFeedback.*;

public final class StockSummonCommand {
    private StockSummonCommand(){}
    public static boolean available(PreparedCohortService.TicketedWorld world,String dimension){
        if(world==null)return false;
        try{return world.liveItems(dimension).map(LiveItemEntities::stockFarmSummonAvailable).orElse(false);}
        catch(IOException|IllegalArgumentException unavailable){return false;}
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> roster,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access)throws IOException{
        if(permission<2||permission>4||!command.startsWith("summon ")||!available(world,source.dimension()))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();
        try{
            String type=ConfigurationPackets.id(in.take());
            if(!StockFarmSpawn.PLAIN_SUMMON.contains(type))return Optional.empty();
            if(in.remaining()!=0&&in.remaining()!=3)return Optional.empty(); // no arbitrary NBT
            Vec3 pos=in.more()?point(in,source):source.motion().position();
            if(in.more()||!finite(pos))return Optional.empty();
            if(Math.floor(pos.x())<-30000000||Math.floor(pos.x())>=30000000||
                    Math.floor(pos.z())<-30000000||Math.floor(pos.z())>=30000000||
                    Math.floor(pos.y())<-20000000||Math.floor(pos.y())>=20000000)
                return reply(true,true,"commands.summon.invalidPosition");
            var items=world.liveItems(source.dimension()).orElseThrow();
            var random=world.commandLootRandom(source.dimension());
            if(random.isEmpty())return Optional.empty();
            var made=items.summonStockFarm(type,pos,random.orElseThrow(),roster.stream().map(PreparedCohortService.Player::id)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()));
            if(made.isEmpty())return reply(true,true,"commands.summon.failed");
            if(!feedback)return Optional.of(List.of());
            var mob=made.orElseThrow();
            var name=new TranslatableText("entity."+type.replace(':','.')).toNbt();
            var shown=new LinkedHashMap<String,Tag>(name.children());
            shown.put("hover_event",new CompoundTag(Map.of("action",new StringTag("show_entity"),
                    "id",new StringTag(type),"uuid",LiveItemEntities.uuidTag(mob.uuid()),"name",name)));
            shown.put("insertion",new StringTag(mob.uuid().toString()));
            var message=new TranslatableText("commands.summon.success",Optional.empty(),
                    List.of(new TranslatableText.Text(new CompoundTag(shown)))).toNbt();
            var admin=new TranslatableText("chat.type.admin",Optional.empty(),
                    List.of(text(source.name()),new TranslatableText.Text(message))).toNbt();
            var fields=new LinkedHashMap<String,Tag>(admin.children());
            fields.put("color",new StringTag("gray"));fields.put("italic",new ByteTag((byte)1));
            access.notifyAdmins(source.id(),new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode());
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
        }catch(LiveItemEntities.DuplicateFarmUuid duplicate){return reply(true,true,"commands.summon.failed.uuid");}
        catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static Vec3 point(StockCommandInput in,PreparedCohortService.Player source){
        String a=in.take(),b=in.take(),c=in.take();
        var p=source.motion().position();
        if(a.startsWith("^")||b.startsWith("^")||c.startsWith("^")){
            var facing=source.motion().facing();
            return CommandLocalCoordinates.position(new Vec3(p.x(),p.y()+source.commandLocalAnchorLift(),p.z()),
                    facing.pitch(),facing.yaw(),local(a),local(b),local(c));
        }
        return new Vec3(axis(a,p.x(),true),axis(b,p.y(),false),axis(c,p.z(),true));
    }
    private static double local(String text){if(!text.startsWith("^"))throw new IllegalArgumentException("mixed local axes");return text.length()==1?0:Double.parseDouble(text.substring(1));}
    private static double axis(String text,double origin,boolean center){
        if(text.startsWith("~"))return origin+(text.length()==1?0:Double.parseDouble(text.substring(1)));
        // Native command reader excludes exponent/+ not accepted by Brigadier.
        if(!text.matches("-?[0-9.]+"))throw new IllegalArgumentException("coordinate");
        double value=Double.parseDouble(text);return center&&text.indexOf('.')<0?value+.5:value;
    }
    private static boolean finite(Vec3 pos){return Double.isFinite(pos.x())&&Double.isFinite(pos.y())&&Double.isFinite(pos.z());}
}
