package calcite.runtime;

import calcite.command.CommandParser;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.TranslatableText;
import calcite.world.PreparedWorldBorder;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Stock world-border commands on the source's live dimension. */
public final class StockBorderCommands {
    private StockBorderCommands() {}

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!command.startsWith("worldborder "))return Optional.empty();
        if(CommandParser.parse(command,permission).output().get("error")!=null)return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();
        String action=in.take();
        var border=world.border(source.dimension());
        var current=border.settings();
        switch(action) {
            case "get" -> {
                return reply(feedback,false,"commands.worldborder.get",formatted(current.size(),0));
            }
            case "set","add" -> {
                boolean add=action.equals("add");
                double given=Double.parseDouble(in.take());
                double size=add?current.size()+given:given;
                long ticks=0;
                if(in.more()) {
                    int duration=CommandParser.timeTicks(in.take(),0).orElseThrow();
                    ticks=add?current.lerpTime()+duration:duration;
                    if(ticks<0)ticks=0;
                }
                if(current.size()==size)return reply(true,true,"commands.worldborder.set.failed.nochange");
                if(size<1)return reply(true,true,"commands.worldborder.set.failed.small");
                if(size>PreparedWorldBorder.MAX_SIZE)return reply(true,true,"commands.worldborder.set.failed.big",
                        new TranslatableText.Number(new FloatTag((float)PreparedWorldBorder.MAX_SIZE)));
                border.setSize(size,ticks);
                access.publishBorderChanges();
                if(ticks>0)return reply(feedback,false,size>current.size()?"commands.worldborder.set.grow":"commands.worldborder.set.shrink",
                        formatted(size,1),formatted(ticks/20.0,2));
                return reply(feedback,false,"commands.worldborder.set.immediate",formatted(size,1));
            }
            case "center" -> {
                String a=in.take(),b=in.take();
                double x,z;
                if(a.startsWith("^")) {
                    double left=offset(a),forward=offset(b);
                    float angle=(source.motion().facing().yaw()+90.0F)*0.017453292F;
                    double cos=tableCos(angle),sin=tableSin(angle);
                    x=source.motion().position().x()+cos*forward+sin*left;
                    z=source.motion().position().z()+sin*forward-cos*left;
                } else {
                    x=coordinate(a,source.motion().position().x());
                    z=coordinate(b,source.motion().position().z());
                }
                // The command's center argument is stored through float coordinates.
                x=(float)x;z=(float)z;
                if(current.x()==x&&current.z()==z)return reply(true,true,"commands.worldborder.center.failed");
                if(Math.abs(x)>PreparedWorldBorder.MAX_CENTER||Math.abs(z)>PreparedWorldBorder.MAX_CENTER)
                    return reply(true,true,"commands.worldborder.set.failed.far",
                            new TranslatableText.Number(new DoubleTag(PreparedWorldBorder.MAX_CENTER)));
                border.setCenter(x,z);
                access.publishBorderChanges();
                return reply(feedback,false,"commands.worldborder.center.success",formatted(x,2),formatted(z,2));
            }
            case "damage" -> {
                boolean buffer=in.take().equals("buffer");
                float value=Float.parseFloat(in.take());
                if(!border.setDamage(buffer,value))return reply(true,true,buffer
                        ?"commands.worldborder.damage.buffer.failed":"commands.worldborder.damage.amount.failed");
                return reply(feedback,false,buffer?"commands.worldborder.damage.buffer.success"
                        :"commands.worldborder.damage.amount.success",formatted(value,2));
            }
            case "warning" -> {
                boolean time=in.take().equals("time");
                String token=in.take();
                int value=time?CommandParser.timeTicks(token,0).orElseThrow():Integer.parseInt(token);
                if(!border.setWarning(time,value))return reply(true,true,time
                        ?"commands.worldborder.warning.time.failed":"commands.worldborder.warning.distance.failed");
                access.publishBorderChanges();
                return time?reply(feedback,false,"commands.worldborder.warning.time.success",formatted(value/20.0,2))
                        :reply(feedback,false,"commands.worldborder.warning.distance.success",number(value));
            }
            default -> {return Optional.empty();}
        }
    }

    private static TranslatableText.Text formatted(double value,int places) {
        return text(String.format(Locale.ROOT,"%."+places+"f",value));
    }
    private static double offset(String token) {
        return token.length()==1?0:Double.parseDouble(token.substring(1));
    }
    private static double coordinate(String token,double origin) {
        if(token.startsWith("~"))return origin+offset(token);
        double value=Double.parseDouble(token);
        return token.indexOf('.')<0?value+.5:value;
    }
    private static float tableSin(double angle) {
        long index=(long)(Math.abs(angle)*10430.378350470453+.5)&65535;
        float v=sinAt(index);
        return angle<0?-v:v;
    }
    private static float tableCos(double angle) {
        return sinAt((long)(Math.abs(angle)*10430.378350470453+16384+.5)&65535);
    }
    private static float sinAt(long index) {
        if(index==0||index==32768)return 0;
        if(index==16384)return 1;
        if(index==49152)return -1;
        return (float)Math.sin(index/10430.378350470453);
    }
}
