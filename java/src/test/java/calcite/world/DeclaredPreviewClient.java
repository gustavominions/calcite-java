package calcite.world;

import calcite.wire.*;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Use the established real encrypted TCP client fixture, not constructed server receipts. */
public final class DeclaredPreviewClient {
    private DeclaredPreviewClient(){}
    public static CompletableFuture<byte[]> start(PreparedCohortListener listener,LoginPackets.Profile verified,
            UUID claimed,UUID session,boolean accepted){
        var result=new CompletableFuture<byte[]>();
        Thread.ofVirtual().start(()->{
            try(var socket=new Socket()){
                socket.connect(listener.boundAddress());socket.setSoTimeout(8000);
                var client=new SavedWorldTcpAdmissionTest.Client(socket);
                client.configure(verified,listener.boundAddress().getPort(),claimed,session,false);
                if(!accepted){
                    byte[] refused=client.next();
                    if(refused!=null&&!Arrays.equals(refused,ConfigurationPackets.finish())){
                        var id=new PacketReader(refused).varInt();
                        if(!PacketRegistry.name(MinecraftProtocol.State.CONFIGURATION,PacketRegistry.Direction.CLIENTBOUND,id).equals("disconnect"))
                            throw new AssertionError("unexpected foreign configuration response");
                    }else if(refused!=null)throw new AssertionError("foreign profile received configuration finish");
                    result.complete(null);return;
                }
                if(!Arrays.equals(client.read(),ConfigurationPackets.finish()))throw new AssertionError("missing verified CONFIG finish");
                client.send(ConfigurationPackets.acceptedFinish());
                boolean login=false,permissions=false,identity=false,started=false;
                byte[] chunk=null;
                for(int i=0;i<64;i++){
                    byte[] body=client.read();
                    String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                            new PacketReader(body).varInt());
                    switch(name){
                        case "login"->{
                            var l=PlayJoinPackets.readLogin(body);
                            if(l.spawn().mode()!=PlayJoinPackets.GameMode.SPECTATOR||!l.onlineMode())
                                throw new AssertionError("not read-only online preview");
                            login=true;
                        }
                        case "entity_event"->{
                            if(PlayJoinBootstrap.readEntityEvent(body).event()!=24)throw new AssertionError("unexpected privileges");
                            permissions=true;
                        }
                        case "player_info_update"->{
                            for(var row:PlayPlayerListPacket.readUpdate(body).entries()){
                                if(!row.id().equals(verified.id())||!row.name().equals(verified.name()))throw new AssertionError("foreign tab identity");
                                identity=true;
                            }
                        }
                        case "player_position"->{
                            var p=PlayJoinBootstrap.readPosition(body);
                            SavedWorldTcpAdmissionTest.ack(client,p);
                            client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        }
                        case "chunk_batch_start"->started=true;
                        case "level_chunk_with_light"->{
                            if(!started||chunk!=null)throw new AssertionError("wrong FULL batch");
                            chunk=body;
                        }
                        case "chunk_batch_finished"->{
                            if(!login||!permissions||!identity||chunk==null||PlayWorldPackets.readBatchFinish(body)!=1)
                                throw new AssertionError("incomplete actual stock batch");
                            client.send(PlayWorldPackets.writeBatchAcknowledged(64));
                            if(client.next()!=null)throw new AssertionError("declared preview continued past bounded receipt");
                            result.complete(chunk);return;
                        }
                        default->{}
                    }
                }
                throw new AssertionError("preview did not publish its FULL");
            }catch(Throwable error){result.completeExceptionally(error);}
        });
        return result;
    }
}
