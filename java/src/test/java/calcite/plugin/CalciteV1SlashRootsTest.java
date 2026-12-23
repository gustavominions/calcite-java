package calcite.plugin;

import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec;
import java.util.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1SlashRootsTest {
    private static final Set<String> STOCK=Set.of("say","give");
    private static final CalciteV1Commands.Source CONSOLE=CalciteV1Commands.Source.console(),RCON=CalciteV1Commands.Source.rcon();
    private static final UUID ID=new UUID(812,1);
    private static final long HANDLE=CalciteV1.Handle.make(1,1,1).raw();
    private static final CalciteV1Commands.Source PLAYER=CalciteV1Commands.Source.player(HANDLE);
    private static final CommandTreePacket.Tree TREE=new CommandTreePacket.Tree(List.of(
            new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0);

    public static void main(String[] ignored)throws Exception{
        var owner=new CalciteV1Commands(new CalciteV1PermissionService(h->h==HANDLE?new CalciteV1PermissionService.Subject(ID,0):null,null));
        var load=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,true,1,0),-1,-1);
        try(var loan=owner.begin(load,"test")){
            eq(loan.register(spec(List.of("/edit","set"),"word",false,"",false)).status(),0);
            eq(loan.register(spec(List.of("/edit","undo"),"word",true,"",false)).status(),0);
            eq(loan.register(spec(List.of("edit"),"word",true,"",false)).status(),0);
            eq(loan.register(spec(List.of("/private"),"word",true,"test.private",false)).status(),0);
            eq(loan.register(spec(List.of("/edit","set"),null,false,"",false)).status(),-12);
            for(var path:List.of(List.of("/"),List.of("//edit"),List.of("edit/"),List.of("edit/all"),List.of("edit","/set")))
                eq(loan.register(spec(path,null,false,"",false)).status(),-14);
            eq(loan.register(spec(List.of("/argument"),"/word",false,"",false)).status(),-14);
            // Unsupported server suggestion loans remain fail-closed, not silently ignored.
            eq(loan.register(spec(List.of("/suggest"),"word",false,"",true)).status(),-14);
            loan.finish(true);
        }
        for(String line:List.of("/edit","/edit set x","test:/edit undo x","edit","give @s stone","/private"))
            eq(owner.names(line,STOCK),true);
        for(String line:List.of("","/","//edit","/give @s stone","/not_registered","/edit/"))
            eq(owner.names(line,STOCK),false);
        for(var sender:List.of(PLAYER,CONSOLE,RCON)) {
            var resolved=owner.resolve("test:/edit undo value",sender,STOCK).orElseThrow();
            var fields=((CompoundTag)NbtCodec.readNetwork(resolved.input())).children();
            eq(fields.get("command"),str("/edit"));
            eq(fields.get("path"),new ListTag(8,List.of(str("/edit"),str("undo"))));
            eq(fields.get("sender"),str(sender.sender().name().toLowerCase(Locale.ROOT)));
            var args=(CompoundTag)fields.get("args");eq(args.children().get("word"),str("value"));
            eq(fields.containsKey("player"),sender==PLAYER);
            eq(owner.resolve("/edit set value",sender,STOCK).isPresent(),sender==PLAYER);
        }
        eq(owner.resolve("/private value",PLAYER,STOCK).isPresent(),false);
        eq(owner.resolve("//edit undo value",CONSOLE,STOCK).isPresent(),false);
        eq(owner.resolve("/give @s stone",CONSOLE,STOCK).isPresent(),false);
        var projected=CalciteV1Commands.roots(CommandTreePacket.read(CommandTreePacket.write(owner.merge(TREE,PLAYER,STOCK))));
        eq(projected.containsAll(List.of("/edit","test:/edit","edit","test:edit")),true);
        eq(projected.contains("/private"),false);
        System.out.println("CalciteV1SlashRootsTest: registered paths, invalid roots, scalar layout, aliases, console/rcon scope and permission filtering");
    }
    private static byte[] spec(List<String> path,String argument,boolean global,String permission,boolean suggest)throws Exception{
        var a=new LinkedHashMap<String,Tag>();
        if(argument!=null){a.put("name",str(argument));a.put("parser",str("word"));if(suggest)a.put("suggest",str("ask_server"));}
        var args=argument==null?List.<Tag>of():List.<Tag>of(new CompoundTag(a));
        return NbtCodec.writeNetwork(new CompoundTag(Map.of("path",new ListTag(8,path.stream().map(s->(Tag)str(s)).toList()),
                "args",new ListTag(args.isEmpty()?0:10,args),"scope",str(global?"global":"region"),"permission",str(permission))));
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
