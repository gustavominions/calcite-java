package calcite.runtime;

// MIT Calcite server/network.calx play_sound_command (CAL-165).
import calcite.command.CommandLocalCoordinates;
import calcite.command.StockPlayerSelectors;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import static calcite.runtime.StockCommandFeedback.*;

/** Stock playsound through the existing player audience and authoritative level random owner. */
public final class StockSoundCommand {
    private static final List<String> SOURCES=List.of("master","music","record","weather","block","hostile",
            "neutral","player","ambient","voice","ui");
    private StockSoundCommand(){}
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> roster,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            Function<PreparedCohortService.Player,Tag> displayedName)throws IOException{
        if(permission<2||permission>4||!command.startsWith("playsound ")&&!command.startsWith("stopsound "))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        if(command.startsWith("stopsound "))return stop(command,feedback,source,roster,access,displayedName);
        var in=new StockCommandInput(command);in.take();
        try{
            // Native Holder.direct names a client-side event; never loads or
            // fetches audio on the server. The stock registry is for suggestions.
            String name=ConfigurationPackets.id(in.take());
            int kind=in.more()?SOURCES.indexOf(in.take()):0;
            if(kind<0)return Optional.empty();
            var category=PlaySoundPackets.Source.values()[kind];
            var executor=roster.stream().filter(p->p.id().equals(source.id())).findFirst();
            List<PreparedCohortService.Player> targets;
            if(in.more()){
                if(executor.isEmpty())return Optional.empty();
                targets=StockPlayerSelectors.select(in.take(),source,roster,executor.orElseThrow());
                if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            }else targets=executor.map(List::of).orElse(List.of());
            Vec3 at=in.more()?point(in,source):source.motion().position();
            float volume=in.more()?Float.parseFloat(in.take()):1f;
            float pitch=in.more()?Float.parseFloat(in.take()):1f;
            float least=in.more()?Float.parseFloat(in.take()):0f;
            if(in.more()||!finite(at)||!Float.isFinite(volume)||!Float.isFinite(pitch)||!Float.isFinite(least)||
                    volume<0||pitch<0||pitch>2||least<0||least>1)return Optional.empty();
            // Exactly one level nextLong, even if every target turns out
            // too far away or in another dimension. Selection failure above
            // does not consume this draw.
            var loan=world.pluginSoundRandom(source.dimension());
            if(loan.isEmpty())return Optional.empty();
            long seed=loan.orElseThrow().getAsLong();
            float range=volume>1f?16f*volume:16f;
            double farthest=(double)(range*range);
            var holder=new PlaySoundPackets.Direct(name,Optional.empty());
            var heard=new ArrayList<PreparedCohortService.Player>();
            for(var p:targets){
                if(!source.dimension().equals(p.dimension()))continue;
                var pos=p.motion().position();
                double dx=at.x()-pos.x(),dy=at.y()-pos.y(),dz=at.z()-pos.z();
                double far=dx*dx+dy*dy+dz*dz;
                double sx=at.x(),sy=at.y(),sz=at.z();float loud=volume;
                if(far>farthest){
                    if(least<=0)continue;
                    double distance=StrictMath.sqrt(far);
                    sx=pos.x()+dx/distance*2.0;sy=pos.y()+dy/distance*2.0;sz=pos.z()+dz/distance*2.0;
                    loud=least;
                }
                var packet=new PlaySoundPackets.At(holder,category,PlaySoundPackets.Position.fromBlocks(sx,sy,sz),loud,pitch,seed);
                access.sendTo(List.of(p.id()),packet.encode());
                heard.add(p);
            }
            if(heard.isEmpty())return reply(true,true,"commands.playsound.failed");
            if(!feedback)return Optional.of(List.of());
            var shown=text(name);
            var said=heard.size()==1?new TranslatableText("commands.playsound.success.single",Optional.empty(),
                    List.of(shown,new TranslatableText.Text(displayedName.apply(heard.getFirst())))):
                    new TranslatableText("commands.playsound.success.multiple",Optional.empty(),List.of(shown,number(heard.size())));
            return success(feedback,source,access,displayedName,said);
        }catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
    /** Native stop_sound_command has no range, level filter or RNG draw. */
    private static Optional<List<byte[]>> stop(String command,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> roster,
            PreparedCohortService.CommandAccess access,Function<PreparedCohortService.Player,Tag> displayedName)throws IOException{
        var in=new StockCommandInput(command);in.take();
        try{
            var executor=roster.stream().filter(p->p.id().equals(source.id())).findFirst();
            if(executor.isEmpty())return Optional.empty();
            var targets=StockPlayerSelectors.select(in.take(),source,roster,executor.orElseThrow());
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            int category=-1;
            if(in.more()){
                String from=in.take();
                if(!from.equals("*")){category=SOURCES.indexOf(from);if(category<0)return Optional.empty();}
            }
            String name=in.more()?ConfigurationPackets.id(in.take()):null;
            if(in.more())return Optional.empty();
            var packet=new PlaySoundPackets.Stop(category<0?Optional.empty():Optional.of(PlaySoundPackets.Source.values()[category]),
                    Optional.ofNullable(name)).encode();
            access.sendTo(targets.stream().map(PreparedCohortService.Player::id).toList(),packet);
            if(!feedback)return Optional.of(List.of());
            String key="commands.stopsound.success."+(category<0?"sourceless.":"source.")+(name==null?"any":"sound");
            var args=new ArrayList<TranslatableText.Argument>();
            if(name!=null)args.add(text(name));
            if(category>=0)args.add(text(SOURCES.get(category)));
            return success(feedback,source,access,displayedName,new TranslatableText(key,Optional.empty(),args));
        }catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
    private static Optional<List<byte[]>> success(boolean feedback,PreparedCohortService.Player source,
            PreparedCohortService.CommandAccess access,Function<PreparedCohortService.Player,Tag> displayedName,
            TranslatableText said)throws IOException{
        if(!feedback)return Optional.of(List.of());
        var message=said.toNbt();
        var admin=new TranslatableText("chat.type.admin",Optional.empty(),
                List.of(new TranslatableText.Text(displayedName.apply(source)),new TranslatableText.Text(message))).toNbt();
        var fields=new HashMap<>(admin.children());
        fields.put("color",new StringTag("gray"));fields.put("italic",new ByteTag((byte)1));
        access.notifyAdmins(source.id(),new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode());
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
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
    private static double local(String token){
        if(!token.startsWith("^"))throw new IllegalArgumentException("mixed local axes");
        return token.length()==1?0:Double.parseDouble(token.substring(1));
    }
    private static double axis(String token,double origin,boolean center){
        if(token.startsWith("~"))return origin+(token.length()==1?0:Double.parseDouble(token.substring(1)));
        double value=Double.parseDouble(token);
        return center&&token.indexOf('.')<0?value+.5:value;
    }
    private static boolean finite(Vec3 p){return Double.isFinite(p.x())&&Double.isFinite(p.y())&&Double.isFinite(p.z());}
}
