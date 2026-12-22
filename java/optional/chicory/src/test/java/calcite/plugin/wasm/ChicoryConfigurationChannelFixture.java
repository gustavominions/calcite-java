package calcite.plugin.wasm;

import calcite.plugin.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class ChicoryConfigurationChannelFixture {
    static void run()throws Exception{
        var bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/config-channel.hex")).replaceAll("\\s",""));
        var binding=new CalciteV1EventRegistration.Binding(0,Map.of(),new CalciteV1ConfigurationChannels());
        var dir=Files.createTempDirectory("wasm-channels");
        try(var data=new CalciteV1DataService(dir,new CalciteV1DataService.Owners(){
            public UUID player(long handle){return null;}
            public String world(long handle){return null;}
        })){
            var services=new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(handle->null,null),
                    data,new CalciteV1GlobalTaskService(1));
            try(var endpoint=ChicoryEndpoint.general("channels",bytes,0,257,binding,services)){
                if(endpoint.load(0).status()!=CalciteV1.MISSING_CAPABILITY)throw new AssertionError("missing channel capability");
            }
            try(var endpoint=ChicoryEndpoint.general("channels",bytes,1L<<17,257,binding,services)){
                var table=new java.util.concurrent.atomic.AtomicReference<CalciteV1ConfigurationChannels>();
                var posted=new ArrayList<calcite.wire.ConfigurationPackets.CustomPayload>();
                long rawHandle=CalciteV1.Handle.make(9,1,1).raw();
                var posts=new CalciteV1ConnectionPosts(table::get,(recipient,states,payload)->{
                    if(recipient!=rawHandle||states!=24)throw new AssertionError("wrong deferred Wasm target or stage mask");posted.add(payload);
                });
                endpoint.bindConnectionPosts(posts);
                if(endpoint.load(0).status()!=0||!endpoint.registrations().orElseThrow().configChannels().equals(List.of("mod:ping")))
                    throw new AssertionError("guest channel registration failed");
                table.set(binding.configChannels().with(endpoint.registrations().orElseThrow()));
                var state=new CalciteV1AdmissionView.ConnectionState(rawHandle);
                var connection=new CalciteV1AdmissionView.Net(rawHandle,3).withState(state)
                        .withChannels(table.get());
                for(int stage:List.of(3,4)){
                    var peer=stage==3?connection:connection.inPlay().withChannels(connection.channels());
                    var raw=new byte[]{0,-1,2,(byte)stage};var reply=endpoint.customPayload(peer,0,raw,stage);
                    if(reply.status()<0||!Arrays.equals(reply.output(),raw))throw new AssertionError("guest payload round trip failed");
                    var sends=state.takePayloads(stage);
                    if(sends.size()!=1||!sends.getFirst().channel().equals("mod:ping")||!Arrays.equals(sends.getFirst().bytes(),raw))
                        throw new AssertionError("guest did not send the opaque response to its connection");
                }
                var captured=new byte[]{-1,0,7};
                if(endpoint.call(2,rawHandle,captured,5).status()<0||!posted.isEmpty())throw new AssertionError("Wasm post not deferred");
                posts.drain(p->true);
                if(posted.size()!=1||!Arrays.equals(posted.getFirst().bytes(),captured))throw new AssertionError("Wasm post not delivered");
                endpoint.call(2,rawHandle,captured,6);posts.drain(p->false);
                if(posted.size()!=1)throw new AssertionError("disabled module sent a payload");
                if(endpoint.call(2,rawHandle,new byte[]{(byte)222},7).status()!=-10)throw new AssertionError("expected guest refusal");
                posts.drain(p->true);
                if(posted.size()!=1)throw new AssertionError("failed guest committed a payload");
            }
        }finally{
            try(var walk=Files.walk(dir)){
                for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }
}
