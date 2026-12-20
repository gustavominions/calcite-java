package calcite;

import calcite.plugin.CalcitePlugin;
import calcite.plugin.PluginContext;
import calcite.plugin.PluginDataKey;
import calcite.plugin.PluginEvent;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class ServerOwnerStopTest {
    public static final class Fixture implements CalcitePlugin {
        private final ArrayList<String> trace=new ArrayList<>();
        private Thread owner;
        private final PluginDataKey saved=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"trace");

        @Override public void onLoad(PluginContext context){
            var loader=Thread.currentThread();
            save(context);
            context.subscribe("server_started",PluginContext.Priority.NORMAL,start->{
                lifecycle(start,"server_started");
                owner=Thread.currentThread();
                trace.add("start "+start.tick()+" "+(owner!=loader));
            });
            context.subscribe("tick_end",PluginContext.Priority.NORMAL,tick->{
                trace.add("tick "+tick.tick()+" "+(Thread.currentThread()==owner));
            });
            context.subscribe("server_stopping",PluginContext.Priority.NORMAL,stop->{
                lifecycle(stop,"server_stopping");
                trace.add("stop "+stop.tick()+" "+(Thread.currentThread()==owner));
            });
        }

        private static void lifecycle(PluginContext context,String name){
            var event=context.currentEvent();
            if(context.phase()!=PluginContext.Phase.EVENT||context.scope()!=PluginEvent.Scope.GLOBAL
                ||event.scope()!=PluginEvent.Scope.GLOBAL||!event.name().equals(name)
                ||event.cancellable()||event.cancelled()||!event.fields().isEmpty()
                ||!event.mutableFields().isEmpty())throw new AssertionError("not an empty global lifecycle event");
        }

        @Override public void onUnload(PluginContext context){
            trace.add("unload "+(Thread.currentThread()==owner));
            save(context);
        }

        private void save(PluginContext context){
            context.write(saved,String.join("\n",trace).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void eq(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    public static void main(String[] args) throws Exception {
        var dir=Files.createTempDirectory("calcite-owner-stop-").toRealPath();
        try{
            var plugin=jar(dir);
            var cli=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var cp=Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                .map(part->Path.of(part).toAbsolutePath().toString()).collect(Collectors.joining(File.pathSeparator));
            var healthy=Files.createDirectory(dir.resolve("healthy"));
            runServer(cli,cp,plugin,healthy,0,0);
            var trace=trace(healthy);
            eq(trace,"start 0 true\ntick 1 true\ntick 2 true\nstop 2 true\nunload true");
            if(args.length==1&&args[0].equals("--trace"))System.out.println(trace+"\ndrained");

            var occupied=Files.createDirectory(dir.resolve("occupied"));
            try(var listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
                runServer(cli,cp,plugin,occupied,listener.getLocalPort(),1);
            }
            eq(trace(occupied),"unload false");
        }finally{
            try(var paths=Files.walk(dir)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }

    private static void runServer(String cli,String cp,Path plugin,Path dir,int port,int exit) throws Exception {
        var log=dir.resolve("server.log");
        var build=new ProcessBuilder(cli,"-cp",cp,"calcite.ServerMain","--port",Integer.toString(port),
            "--ticks","2","--data",dir.toString(),"--trusted-plugin","stopfixture="+plugin)
            .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        var child=build.start();
        try{
            if(!child.waitFor(15,TimeUnit.SECONDS))throw new AssertionError("CLI did not stop");
            if(child.exitValue()!=exit)throw new AssertionError(Files.readString(log));
        }finally{
            if(child.isAlive()){child.destroyForcibly();child.waitFor(5,TimeUnit.SECONDS);}
        }
        var messages=Files.readAllLines(log);
        boolean listening=messages.stream().anyMatch(line->line.startsWith("Listening on 127.0.0.1:"));
        boolean stopped=messages.contains("Stopped after 2 completed ticks.");
        if(exit==0 ? !listening||!stopped : listening||stopped
            ||messages.stream().noneMatch(line->line.startsWith("Server failed: java.net.BindException")))
            throw new AssertionError(messages);
    }

    private static String trace(Path dir) throws IOException {
        try(var input=new DataInputStream(Files.newInputStream(dir.resolve("plugin-data/stopfixture/records-v1.bin")))){
            eq(input.readInt(),0x434a5031);
            eq(input.readInt(),1);
            eq(input.readUnsignedByte(),PluginDataKey.Owner.GLOBAL.ordinal());
            eq(input.readUTF(),"");
            eq(input.readUTF(),"trace");
            var trace=new String(input.readNBytes(input.readInt()),StandardCharsets.UTF_8);
            eq(input.read(),-1);
            return trace;
        }
    }

    private static Path jar(Path dir) throws IOException {
        var manifest=new Manifest();
        var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id","stopfixture");
        attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Capabilities","events,persistence");
        var path=dir.resolve("fixture.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(path),manifest)){
            var cls=Fixture.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(cls));
            try(var bytes=Fixture.class.getResourceAsStream("/"+cls)){Objects.requireNonNull(bytes).transferTo(out);}
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((Fixture.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return path;
    }
}
