package calcite.world;

import calcite.plugin.*;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Inspect the connected and typed hosts from an actual encrypted configuration packet. */
public final class ConfigurationPluginHostTcpTest {
    private static final UUID SERVER = new UUID(7,9);
    private static final LoginPackets.Profile PLAYER = new LoginPackets.Profile(new UUID(5,1),"ConfigPeer",List.of());

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) throws Exception {
        String path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(path==null) { StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT"); return; }
        var registries=PinnedVanillaRegistrySnapshot.load(Path.of(path));
        var root=Files.createTempDirectory("connection-info");
        var stop=new AtomicBoolean();
        var started=new AtomicBoolean();
        var notices=new ArrayBlockingQueue<Map<String,Tag>>(2);
        var policy=new PreparedCohortService.Policy("fixture",SERVER,32,true,new TickRate(),
                ()->17L,2,2000,Duration.ofSeconds(4));
        var module=new CalciteV1CohortRuntime.Module("view",1,1,()->new CalciteV1PluginRuntime.Module(){
            public int abiVersion(){return 0x10001;}
            public void close(){}
            public int onLoad(CalciteV1.ContextToken t, CalciteV1Core api){
                byte[] out=new byte[8];
                check(api.eventFlags(t,out,0)==CalciteV1.WRONG_PHASE,"load is not an event");
                if (api.dispatch(74,t,out,42,1,0)!=0) return -1;
                return api.dispatch(74,t,out,CalciteV1ResourcePackStatus.EVENT,1,0);
            }
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api) throws Exception {
                var flags=new byte[]{-1,-1,-1,-1};
                check(api.eventFlags(t,flags,0)==0 && java.util.Arrays.equals(flags,new byte[4]),"read-only notification");
                if (target==42) { started.set(true); return 0; }
                check(started.get(),"missing startup notification");
                var frame=new byte[length];
                check(api.dispatch(6,t,frame,0,length)==length,"event input");
                long raw=((LongTag)((CompoundTag)NbtCodec.readNetwork(frame)).children().get("connection")).value();
                int action=((IntTag)((CompoundTag)NbtCodec.readNetwork(frame)).children().get("action")).value();
                var marker=new byte[]{11,22,33};
                if(action==3){
                    check(api.connectionStateRead(t,raw,marker,0,3)==0,"state from previous socket leaked");
                    check(api.connectionStateWrite(t,raw,marker,0,3)==0,"store accepted");
                }else{
                    byte[] stored=new byte[3];
                    check(api.connectionStateRead(t,CalciteV1AdmissionView.CURRENT_CONNECTION,stored,0,3)==3
                            &&java.util.Arrays.equals(stored,marker),"state did not survive the next callback");
                }
                for(int call:List.of(209,210))
                    check(api.dispatch(call,t,marker,raw,0,3)==CalciteV1.UNSUPPORTED,"unnegotiated state ABI");
                int size=api.connectionInfo(t,CalciteV1AdmissionView.CURRENT_CONNECTION,new byte[0],0,0);
                check(size>0,"no connection info");
                byte[] wire=new byte[size];
                check(api.dispatch(135,t,wire,0,size)==size,"retained info");
                byte[] real=new byte[size];
                check(api.connectionInfo(t,raw,real,0,size)==size && java.util.Arrays.equals(wire,real),"handle mismatch");
                check(api.connectionInfo(t,raw+1,real,0,size)==-3,"unrelated connection");
                check(api.connectionInfo(t,0,real,0,size)==-2,"non-connection handle");
                check(api.connectionInfo(t,raw,real,1,size)==-1,"out of bounds");
                check(api.connectionInfo(new CalciteV1.ContextToken(t.raw()^1),raw,real,0,size)==CalciteV1.STALE_CONTEXT,
                        "stale invocation");
                check(api.dispatch(212,t,real,raw,0,size)==CalciteV1.UNSUPPORTED,"unnegotiated binary ABI");
                var info=((CompoundTag)NbtCodec.readNetwork(wire)).children();
                check(info.get("handle").equals(new LongTag(raw)),"snapshot identity");
                notices.add(info);
                return 0;
            }
        });
        try {
            SavedWorldStartTest.setUp(root);
            var runtime=new CalciteV1CohortRuntime(List.of(module),root.resolve("plugins"),(tick,players)->!stop.get());
            try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,100,5000,2);
                var executor=Executors.newSingleThreadExecutor()){
                var address=listener.boundAddress();
                var drive=executor.submit(()->PreparedCohortService.run(listener,root,registries,
                        (name,digest,peer)-> name.equals(PLAYER.name()) && peer.isLoopbackAddress() ? Optional.of(PLAYER) : Optional.empty(),
                        policy,(ack,placed)->{ throw new AssertionError("unexpected play admission"); },runtime));
                try {
                    for(String host:List.of("node.example?_o=play.example%3A25565\0FML3","plain.example")){
                        try(var socket=new Socket(address.getAddress(),address.getPort())){
                            socket.setSoTimeout(5000);
                            var client=new SavedWorldTcpAdmissionTest.Client(socket);
                            client.enterConfiguration(PLAYER,address.getPort(),PLAYER.id(),SERVER,host);
                            client.send(ConfigurationPackets.writeResourcePackReply(new ConfigurationPackets.ResourcePackReply(
                                    UUID.randomUUID(),ConfigurationPackets.ResourcePackAction.ACCEPTED)));
                            var info=notices.poll(5,TimeUnit.SECONDS);
                            check(info!=null,"configuration callback was not delivered");
                            boolean direct=host.startsWith("plain");
                            check(info.get("host").equals(new StringTag(direct?"plain.example":"node.example")),"host");
                            check(info.get("typed_host").equals(new StringTag(direct?"plain.example":"play.example")),"typed host");
                            check(info.get("peer_ip").equals(new StringTag(socket.getLocalAddress().getHostAddress())) &&
                                    info.get("peer_port").equals(new IntTag(socket.getLocalPort())),"peer address");
                            check(info.get("port").equals(new IntTag(address.getPort())),"advertised port");
                            for(String flag:List.of("online_mode","encrypted","compressed"))
                                check(info.get(flag).equals(new ByteTag((byte)1)),flag);
                            for(String flag:List.of("velocity_forwarding","translated"))
                                check(info.get(flag).equals(new ByteTag((byte)0)),flag);
                            check(info.get("compression_threshold").equals(new IntTag(32)) &&
                                    info.get("state").equals(new IntTag(3)) && info.get("protocol").equals(new IntTag(779)) &&
                                    info.get("server_protocol").equals(new IntTag(779)) &&
                                    info.get("server_version").equals(new StringTag("26.4.1")) && info.size()==16,"metadata");
                            client.send(ConfigurationPackets.writeResourcePackReply(new ConfigurationPackets.ResourcePackReply(
                                    UUID.randomUUID(),ConfigurationPackets.ResourcePackAction.DOWNLOADED)));
                            check(info.equals(notices.poll(5,TimeUnit.SECONDS)),"second callback on the same peer");
                        }
                    }
                } finally {
                    stop.set(true);
                    drive.get(12,TimeUnit.SECONDS);
                }
            }
        } finally {
            try(var files=Files.walk(root)){
                for(var p:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("configuration plugin host: direct and SRV-style encrypted peers passed");
    }
}
