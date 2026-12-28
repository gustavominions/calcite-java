package calcite.runtime;

import calcite.game.BlockPos;
import calcite.command.CommandParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Token boundaries for the stock commands that accept nested SNBT and selectors. */
final class StockCommandInput {
    static boolean valid(String command,int permission)throws IOException {
        try{return CommandParser.parse(command,permission).output().get("error")==null;}
        catch(CommandParser.UnsupportedArgument unsupported){return false;}
    }
    private final List<String> tokens;
    private int cursor;

    StockCommandInput(String command) {
        var out=new ArrayList<String>();
        int start=0,depth=0;
        char quote=0;
        boolean escape=false;
        for(int i=0;i<command.length();i++) {
            char c=command.charAt(i);
            if(quote!=0) {
                if(escape)escape=false;
                else if(c=='\\')escape=true;
                else if(c==quote)quote=0;
            } else if(c=='\''||c=='"')quote=c;
            else if(c=='['||c=='{'||c=='(')depth++;
            else if(c==']'||c=='}'||c==')')depth--;
            else if(c==' '&&depth==0) {
                if(i>start)out.add(command.substring(start,i));
                start=i+1;
            }
        }
        if(start<command.length())out.add(command.substring(start));
        tokens=List.copyOf(out);
    }
    boolean more(){return cursor<tokens.size();}
    int remaining(){return tokens.size()-cursor;}
    String take(){if(!more())throw new IllegalArgumentException("missing argument");return tokens.get(cursor++);}
    String peek(){return more()?tokens.get(cursor):"";}
    BlockPos position(PreparedCohortService.Player source) {return position(StockCommandPose.player(source));}
    BlockPos position(StockCommandPose source) {
        var p=source.position();
        String a=take(),b=take(),c=take();
        if(a.startsWith("^")||b.startsWith("^")||c.startsWith("^")) {
            var angles=source.facing();
            var origin=new calcite.game.Vec3(p.x(),p.y()+source.anchorLift(),p.z());
            var local=calcite.command.CommandLocalCoordinates.position(origin,angles.pitch(),angles.yaw(),
                    localOffset(a),localOffset(b),localOffset(c));
            return new BlockPos(floor(local.x()),floor(local.y()),floor(local.z()));
        }
        return new BlockPos(axis(a,p.x()),axis(b,p.y()),axis(c,p.z()));
    }
    private static int axis(String text,double origin) {
        double value;
        if(text.startsWith("~"))value=origin+(text.length()==1?0:Double.parseDouble(text.substring(1)));
        else value=Double.parseDouble(text);
        return floor(value);
    }
    private static double localOffset(String token) {
        if(!token.startsWith("^"))throw new IllegalArgumentException("mixed local coordinates");
        return token.length()==1?0:Double.parseDouble(token.substring(1));
    }
    private static int floor(double value) {
        if(!Double.isFinite(value)||value<Integer.MIN_VALUE||value>Integer.MAX_VALUE)
            throw new IllegalArgumentException("invalid coordinate");
        return (int)Math.floor(value);
    }
}
