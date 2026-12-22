package calcite.runtime;

import calcite.command.StockParticleArguments;
import calcite.command.StockPlayerSelectors;
import calcite.game.Vec3;
import calcite.wire.PlayParticlePackets;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import static calcite.runtime.StockCommandFeedback.*;

public final class StockParticleCommand {
    static boolean inRange(double x,double y,double z,double px,double py,double pz,double squaredRange) {
        double dx=x-(Math.floor(px)+.5),dy=y-(Math.floor(py)+.5),dz=z-(Math.floor(pz)+.5);
        return dx*dx+dy*dy+dz*dz<squaredRange;
    }
    private StockParticleCommand(){}
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!command.startsWith("particle "))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var input=new StockCommandInput(command);
        input.take();
        try {
            var particle=StockParticleArguments.decode(input.take());
            var at=input.more()?point(input,source,true):source.motion().position();
            var delta=input.more()?point(input,source,false):new Vec3(0,0,0);
            float speed=input.more()?Float.parseFloat(input.take()):0;
            int count=input.more()?Integer.parseInt(input.take()):0;
            boolean force=input.more()&&input.take().equals("force");
            var targets=input.more()?StockPlayerSelectors.select(input.take(),source,players):players;
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            if(input.more()||!Float.isFinite(speed)||speed<0||count<0||!finite(at)||!finite(delta)||!Float.isFinite((float)delta.x())||
                    !Float.isFinite((float)delta.y())||!Float.isFinite((float)delta.z()))return Optional.empty();
            double range=force?512:32,limit=range*range;
            var recipients=targets.stream().filter(p->p.dimension().equals(source.dimension()))
                .filter(p->{
                    var pos=p.motion().position();
                    return inRange(at.x(),at.y(),at.z(),pos.x(),pos.y(),pos.z(),limit);
                }).map(PreparedCohortService.Player::id).distinct().toList();
            if(recipients.isEmpty())return reply(true,true,"commands.particle.failed");
            byte[] packet;
            try {
                packet=new PlayParticlePackets.Update(particle,force,false,at.x(),at.y(),at.z(),
                        (float)delta.x(),(float)delta.y(),(float)delta.z(),speed,speed,speed,count,
                        PlayParticlePackets.Randomization.DEFAULT).encode();
            } catch(calcite.wire.ProtocolException unencodable) {
                return reply(true,true,"commands.particle.failed");
            }
            access.sendTo(recipients,packet);
            return reply(feedback,false,"commands.particle.success",text(particle.type().key()));
        } catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
    private static boolean finite(Vec3 p) {
        return Double.isFinite(p.x())&&Double.isFinite(p.y())&&Double.isFinite(p.z());
    }
    private static Vec3 point(StockCommandInput input,PreparedCohortService.Player source,boolean center) {
        String a=input.take(),b=input.take(),c=input.take();
        var origin=source.motion().position();
        if(a.startsWith("^")){
            if(!b.startsWith("^")||!c.startsWith("^"))throw new IllegalArgumentException("mixed coordinates");
            double left=offset(a),up=offset(b),front=offset(c);
            var facing=source.motion().facing();
            double yaw=Math.toRadians(facing.yaw()),pitch=Math.toRadians(facing.pitch());
            double sy=Math.sin(yaw),cy=Math.cos(yaw),sp=Math.sin(pitch),cp=Math.cos(pitch);
            return new Vec3(origin.x()+left*cy-up*sy*sp-front*sy*cp,
                    origin.y()+up*cp-front*sp,origin.z()+left*sy+up*cy*sp+front*cy*cp);
        }
        return new Vec3(axis(a,origin.x(),center),axis(b,origin.y(),false),axis(c,origin.z(),center));
    }
    private static double offset(String token){return token.length()==1?0:Double.parseDouble(token.substring(1));}
    private static double axis(String token,double origin,boolean center) {
        if(token.startsWith("~"))return origin+offset(token);
        double value=Double.parseDouble(token);
        return center&&token.indexOf('.')<0?value+.5:value;
    }
}
