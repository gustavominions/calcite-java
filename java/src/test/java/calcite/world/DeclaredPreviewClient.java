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
    /** Complete actual held 25-column join, acknowledge movement bootstrap
     * and every batch, then send one ordinary horizontal movement before
     * a clean framed EOF. No locally manufactured server receipt. */
    public static CompletableFuture<Integer> walk(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session){return actor(listener,profile,claimed,session,false,false,false,false,null,null);}
    public static CompletableFuture<Integer> walk(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session,boolean rejectedAction){return actor(listener,profile,claimed,session,rejectedAction,false,false,false,null,null);}
    public static CompletableFuture<Integer> place(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session){return actor(listener,profile,claimed,session,false,true,false,false,null,null);}
    public static CompletableFuture<Integer> refusedPlacement(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session){return actor(listener,profile,claimed,session,false,true,true,false,null,null);}
    public static CompletableFuture<Integer> area(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session){return actor(listener,profile,claimed,session,false,true,false,true,null,null);}
    @FunctionalInterface public interface SurvivalAck { void verify() throws Exception; }
    public static CompletableFuture<Integer> survive(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session,SurvivalAck durable){
        return actor(listener,profile,claimed,session,false,false,false,false,Objects.requireNonNull(durable),null);
    }
    public interface DirtBreakReceipt {
        void beforeMiningTime()throws Exception;
        void durable(UUID newborn)throws Exception;
    }
    public interface StoneMiningReceipt extends DirtBreakReceipt {
        int wornDamage();
        default boolean toolBroken(){return false;}
        default DeclaredStockHarvest harvest(){return DeclaredStockHarvest.STONE;}
    }
    public interface DirtPickupReceipt extends DirtBreakReceipt {
        boolean faultExpected();
        void collected(UUID newborn)throws Exception;
    }
    public interface StonePickupReceipt extends StoneMiningReceipt,DirtPickupReceipt {}
    public interface StoneCycleReceipt extends StonePickupReceipt {
        boolean placeRequested();
        default calcite.game.PlayerBlockUse.Face placementFace(){return calcite.game.PlayerBlockUse.Face.UP;}
        void placed(UUID recovered)throws Exception;
    }
    public static CompletableFuture<Integer> breakDirt(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session,DirtBreakReceipt receipt){
        return actor(listener,profile,claimed,session,false,false,false,false,null,Objects.requireNonNull(receipt));
    }
    private static CompletableFuture<Integer> actor(PreparedCohortListener listener,LoginPackets.Profile profile,
            UUID claimed,UUID session,boolean rejectedAction,boolean creativePlacement,boolean rejectPlacement,boolean area,SurvivalAck survival,DirtBreakReceipt digging){
        var result=new CompletableFuture<Integer>();
        Thread.ofVirtual().start(()->{
            try(var socket=new Socket()){
                socket.connect(listener.boundAddress());socket.setSoTimeout(10000);
                var client=new SavedWorldTcpAdmissionTest.Client(socket);
                client.configure(profile,listener.boundAddress().getPort(),claimed,session,false);
                if(!Arrays.equals(client.read(),ConfigurationPackets.finish()))throw new AssertionError("missing verified pose CONFIG finish");
                client.send(ConfigurationPackets.acceptedFinish());
                boolean login=false,permissions=false,inventory=false;var chunks=new HashSet<ChunkPos>();
                for(int i=0;i<128;i++){
                    byte[] body=client.read();String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
                    switch(name){
                        case "login"->{
                            var l=PlayJoinPackets.readLogin(body);
                            if(l.spawn().mode()!=(creativePlacement?PlayJoinPackets.GameMode.CREATIVE:PlayJoinPackets.GameMode.SURVIVAL)||!l.onlineMode())
                                throw new AssertionError("not exact ordinary verified saved game mode");
                            login=true;
                        }
                        case "entity_event"->{
                            if(PlayJoinBootstrap.readEntityEvent(body).event()!=24)throw new AssertionError("unexpected pose privileges");
                            permissions=true;
                        }
                        case "container_set_content"->{
                            var content=PlayContainerPackets.readContent(body,ScalarItemStacks.builtin().stockMapCodec());
                            if(content.slots().size()!=46||content.slots().get(38)==null||content.slots().get(38).count()!=7)
                                throw new AssertionError("actual stock saved inventory missing");
                            inventory=true;
                        }
                        case "player_position"->{
                            var p=PlayJoinBootstrap.readPosition(body);
                            if(p.x()!=(area||digging!=null&&!(digging instanceof DirtPickupReceipt)?14.5:1.5)||p.y()!=80||p.z()!=1.5)throw new AssertionError("actual saved pose missing");
                            SavedWorldTcpAdmissionTest.ack(client,p);
                            client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        }
                        case "level_chunk_with_light"->{
                            if(!chunks.add(ChunkPacket.decode(body).position()))throw new AssertionError("duplicate held FULL pose batch");
                        }
                        case "chunk_batch_finished"->{
                            client.send(PlayWorldPackets.writeBatchAcknowledged(64));
                            if(chunks.size()==25){
                                if(!login||!permissions||!inventory)throw new AssertionError("incomplete verified actor prelude");
                                client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(area||digging!=null&&!(digging instanceof DirtPickupReceipt)?15.5:2.5,80,1.5,45f,10f,1)));
                                client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                if(rejectedAction)client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(
                                        0,new calcite.game.BlockPos(1,79,1).pack(),1,17)));
                                if(area){
                                    var east=new calcite.game.BlockPos(16,79,1);var center=new calcite.game.BlockPos(14,79,2);
                                    var custom=new calcite.game.BlockPos(15,79,2);var eastTarget=east.offset(0,1,0);var centerTarget=center.offset(0,1,0);
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,east.pack(),1,.5f,1,.5f,false,false,41)));
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,center.pack(),1,.5f,1,.5f,false,false,42)));
                                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(0,eastTarget.pack(),1,43)));
                                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(0,custom.pack(),1,44)));
                                    var acknowledgements=new LinkedHashSet<Integer>();boolean eastPlaced=false,eastBroken=false,centerPlaced=false;
                                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new NbtCodec.StringTag("minecraft:stone"));
                                    for(int k=0;k<256&&acknowledgements.size()<4;k++){
                                        var response=client.read();var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                        if(kind.equals("block_update")){
                                            var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                            if(update.packedPosition()==eastTarget.pack()&&update.stateId()==stone)eastPlaced=true;
                                            if(update.packedPosition()==eastTarget.pack()&&update.stateId()==0)eastBroken=true;
                                            if(update.packedPosition()==centerTarget.pack()&&update.stateId()==stone)centerPlaced=true;
                                            if(update.packedPosition()==custom.pack()&&update.stateId()==0)throw new AssertionError("declared block broken by stock action");
                                        }else if(kind.equals("block_changed_ack"))
                                            acknowledgements.add(((PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response)).sequence());
                                    }
                                    if(!acknowledgements.equals(Set.of(41,42,43,44))||!eastPlaced||!eastBroken||!centerPlaced)
                                        throw new AssertionError("area ordinary placement/digging receipt mismatch "+acknowledgements);
                                }else if(digging!=null){
                                    boolean pickup=digging instanceof DirtPickupReceipt,stoneMining=digging instanceof StoneMiningReceipt;
                                    var family=stoneMining?((StoneMiningReceipt)digging).harvest():null;
                                    var custom=pickup?new calcite.game.BlockPos(1,79,1):new calcite.game.BlockPos(15,79,2);
                                    var dirt=pickup?new calcite.game.BlockPos(4,80,3):new calcite.game.BlockPos(16,80,2);
                                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(0,custom.pack(),1,61)));
                                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(0,dirt.pack(),1,62)));
                                    var initial=new LinkedHashSet<Integer>();
                                    for(int k=0;k<64&&initial.size()<2;k++){
                                        var response=client.read();var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                        if(kind.equals("block_changed_ack"))initial.add(((PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response)).sequence());
                                        else if(kind.equals("block_update")){
                                            var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                            if(update.packedPosition()==custom.pack()&&update.stateId()==0)throw new AssertionError("custom state broken");
                                        }
                                    }
                                    if(!initial.equals(Set.of(61,62)))throw new AssertionError("missing initial native mining ACKs");
                                    client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(3,dirt.pack(),1,63)));
                                    // A burst of packet tick ends cannot accelerate the actual owner clock.
                                    for(int k=0;k<20;k++)client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                    Thread.sleep(120);digging.beforeMiningTime();
                                    long wait=800;
                                    if(stoneMining){
                                        var facts=calcite.game.Mining.Blocks.builtin();
                                        float hard=facts.hardness(VanillaWorldRegistries.v26_4_1().blockType(family.sourceState()));
                                        // Plain wooden pickaxe speed 2, native grounded divisor 30.
                                        wait=Math.max(900,(long)Math.ceil(hard*15F)*50+300);
                                    }
                                    Thread.sleep(wait);
                                    client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                    boolean delta=false,metadata=false,acknowledged=false,worn=!stoneMining;
                                    boolean expectBreak=stoneMining&&((StoneMiningReceipt)digging).toolBroken(),breakEvent=!expectBreak;
                                    UUID newborn=null;int entity=-1;
                                    for(int k=0;k<256&&!acknowledged;k++){
                                        var response=client.read();var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                        if(kind.equals("block_update")){
                                            var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                            if(update.packedPosition()==dirt.pack()&&update.stateId()==0)delta=true;
                                        }else if(kind.equals("add_entity")){
                                            var spawn=(PlayEntityPackets.Spawn)PlayEntityPackets.read(response);
                                            if(newborn!=null)throw new AssertionError("duplicate drop pairing");
                                            newborn=spawn.uuid();entity=spawn.entity();
                                        }else if(kind.equals("set_entity_data")){
                                            var r=new PacketReader(response);r.varInt();
                                            if(r.varInt()==entity){
                                                if(r.u8()!=8||r.varInt()!=7)throw new AssertionError("wrong loose item metadata");
                                                var stack=ScalarItemStacks.builtin().stockMapCodec().read(r);
                                                if(stack==null||stack.item()!=StockItemData.id(stoneMining?family.item():"minecraft:dirt")||stack.count()!=1||r.u8()!=255)
                                                    throw new AssertionError("wrong actual dirt drop stack");
                                                metadata=true;
                                            }
                                        }else if(kind.equals("container_set_slot")&&digging instanceof StoneMiningReceipt mining){
                                            var slot=PlayContainerPackets.readSlot(response,ScalarItemStacks.builtin().stockMapCodec());
                                            if(slot.container()!=0||slot.slot()!=39||(expectBreak?slot.stack()!=null:slot.stack()==null||
                                                    slot.stack().item()!=StockItemData.id("minecraft:wooden_pickaxe")||slot.stack().count()!=1||
                                                    !new ScalarItemStacks.NumberValue(mining.wornDamage()).equals(ScalarItemStacks.builtin().effective(slot.stack(),ScalarItemStacks.Component.DAMAGE))))
                                                throw new AssertionError("native mining tool wear/empty packet differs");
                                            worn=true;
                                        }else if(kind.equals("entity_event")&&stoneMining){
                                            var event=PlayJoinBootstrap.readEntityEvent(response);
                                            if(event.event()==47){
                                                if(!expectBreak||breakEvent||event.entityId()!=1)throw new AssertionError("unexpected tool break event");
                                                breakEvent=true;
                                            }
                                        }else if(kind.equals("block_changed_ack")){
                                            var ack=(PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response);
                                            if(ack.sequence()==63){if(newborn==null||!worn||!breakEvent)throw new AssertionError("STOP ACK before item/tool pairing");digging.durable(newborn);acknowledged=true;}
                                        }
                                    }
                                    if(!delta||!metadata||!worn||!breakEvent||!acknowledged)throw new AssertionError("actual durable ordinary mining missing packet");
                                    if(digging instanceof DirtPickupReceipt collection){
                                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(3.5,80,2.5,45f,10f,1)));
                                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(4.5,80,3.5,45f,10f,1)));
                                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                        Thread.sleep(900);client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                                        boolean take=false,inventoryAfter=false,removed=false;int recoveredSlot=-1;
                                        for(int k=0;k<256&&!removed;k++){
                                            byte[] response=client.next();
                                            if(response==null){
                                                if(!collection.faultExpected()||take||inventoryAfter)throw new AssertionError("unexpected pickup EOF/partial packet");
                                                result.complete(chunks.size());return;
                                            }
                                            var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                            if(kind.equals("take_item_entity")){
                                                var packet=PlayItemEntityPackets.readTake(response);
                                                if(packet.item()!=entity||packet.collector()!=1||packet.amount()!=1||take)
                                                    throw new AssertionError("incorrect or repeated native take");
                                                collection.collected(newborn);take=true;
                                            }else if(kind.equals("container_set_content")){
                                                var content=PlayContainerPackets.readContent(response,ScalarItemStacks.builtin().stockMapCodec());
                                                int harvestCount=content.slots().stream().filter(Objects::nonNull)
                                                        .filter(stack->stack.item()==StockItemData.id(stoneMining?family.item():"minecraft:dirt")).mapToInt(ScalarItemStacks.Stack::count).sum();
                                                if(harvestCount!=1||!take)throw new AssertionError("pickup menu differs or arrived before take");
                                                if(stoneMining)for(int slot=36;slot<=44;slot++){
                                                    var value=content.slots().get(slot);
                                                    if(value!=null&&value.item()==StockItemData.id(family.item()))recoveredSlot=slot-36;
                                                }
                                                inventoryAfter=true;
                                            }else if(kind.equals("remove_entities")){
                                                var removal=(PlayEntityPackets.Remove)PlayEntityPackets.read(response);
                                                if(removal.entities().contains(entity)){if(!take||!inventoryAfter)throw new AssertionError("remove before durable pickup and inventory");removed=true;}
                                            }
                                        }
                                        if(!take||!inventoryAfter||!removed||collection.faultExpected())throw new AssertionError("durable pickup native packets incomplete");
                                        if(collection instanceof StoneCycleReceipt cycle&&cycle.placeRequested()){
                                            if(recoveredSlot<0)throw new AssertionError("native recovered cobble hotbar slot missing");
                                            client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)recoveredSlot)));
                                            var face=cycle.placementFace();var target=new calcite.game.BlockPos(5,80,3);
                                            var clicked=switch(face){
                                                case UP->target.offset(0,-1,0);case DOWN->target.offset(0,1,0);
                                                case WEST->target.offset(1,0,0);case EAST->target.offset(-1,0,0);
                                                case NORTH->target.offset(0,0,1);case SOUTH->target.offset(0,0,-1);
                                            };
                                            float hitX=face==calcite.game.PlayerBlockUse.Face.WEST?0:face==calcite.game.PlayerBlockUse.Face.EAST?1:.5f;
                                            float hitY=face==calcite.game.PlayerBlockUse.Face.DOWN?0:face==calcite.game.PlayerBlockUse.Face.UP?1:.5f;
                                            float hitZ=face==calcite.game.PlayerBlockUse.Face.NORTH?0:face==calcite.game.PlayerBlockUse.Face.SOUTH?1:.5f;
                                            client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,clicked.pack(),face.ordinal(),hitX,hitY,hitZ,false,false,64)));
                                            boolean empty=false,block=false,confirmed=false;
                                            int cobble=family.placementState(face);
                                            for(int k=0;k<128&&!confirmed;k++){
                                                var response=client.read();var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                                if(kind.equals("container_set_slot")){
                                                    var slot=PlayContainerPackets.readSlot(response,ScalarItemStacks.builtin().stockMapCodec());
                                                    if(slot.container()!=0||slot.slot()!=36+recoveredSlot||slot.stack()!=null)
                                                        throw new AssertionError("recovered cobble slot was not consumed");
                                                    empty=true;
                                                }else if(kind.equals("block_update")){
                                                    var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                                    if(update.packedPosition()==target.pack()&&update.stateId()==cobble)block=true;
                                                }else if(kind.equals("block_changed_ack")){
                                                    var ack=(PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response);
                                                    if(ack.sequence()==64){
                                                        if(!empty||!block)throw new AssertionError("cobble placement ACK before inventory/block delta");
                                                        cycle.placed(newborn);confirmed=true;
                                                    }
                                                }
                                            }
                                            if(!confirmed)throw new AssertionError("recovered cobble placement did not acknowledge");
                                        }
                                    }
                                }else if(survival!=null){
                                    var custom=new calcite.game.BlockPos(1,79,1);
                                    var ordinary=new calcite.game.BlockPos(3,79,2);var target=ordinary.offset(0,1,0);
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,custom.pack(),1,.5f,1,.5f,false,false,51)));
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,ordinary.pack(),1,.5f,1,.5f,false,false,52)));
                                    boolean denied=false,placed=false,delta=false,consumed=false;
                                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new NbtCodec.StringTag("minecraft:stone"));
                                    for(int k=0;k<128&&!placed;k++){
                                        var response=client.read();
                                        var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                        if(kind.equals("block_update")){
                                            var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                            if(update.packedPosition()==custom.offset(0,1,0).pack()&&update.stateId()==stone)
                                                throw new AssertionError("Survival custom clicked block admitted");
                                            if(update.packedPosition()==target.pack()&&update.stateId()==stone)delta=true;
                                        }else if(kind.equals("container_set_slot")){
                                            var slot=PlayContainerPackets.readSlot(response,ScalarItemStacks.builtin().stockMapCodec());
                                            if(slot.container()!=0||slot.slot()!=38||slot.stack()==null||slot.stack().count()!=6)
                                                throw new AssertionError("incorrect actual Survival slot delta");
                                            consumed=true;
                                        }else if(kind.equals("block_changed_ack")){
                                            var ack=(PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response);
                                            if(ack.sequence()==51)denied=true;
                                            else if(ack.sequence()==52){survival.verify();placed=true;}
                                        }
                                    }
                                    if(!denied||!placed||!delta||!consumed)throw new AssertionError("Survival durable packet receipt mismatch");
                                }else if(creativePlacement){
                                    // First try a declared custom support (must
                                    // refuse); then exactly the operator-owned
                                    // ordinary clicked face and destination.
                                    var custom=new calcite.game.BlockPos(1,79,1);
                                    var ordinary=new calcite.game.BlockPos(3,79,1);
                                    var target=ordinary.offset(0,1,0);
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,custom.pack(),1,.5f,1,.5f,false,false,31)));
                                    client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,ordinary.pack(),1,.5f,1,.5f,false,false,32)));
                                    boolean denied=false,placed=false,delta=false;
                                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new NbtCodec.StringTag("minecraft:stone"));
                                    for(int k=0;k<128&&!placed;k++){
                                        var response=client.read();
                                        var kind=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(response).varInt());
                                        if(kind.equals("block_update")){
                                            var update=(PlayBlockActionPackets.Update)PlayBlockActionPackets.readResponse(response);
                                            if(update.packedPosition()==custom.offset(0,1,0).pack()&&update.stateId()==stone)
                                                throw new AssertionError("custom clicked block admitted ordinary placement");
                                            if(update.packedPosition()==target.pack()&&update.stateId()==stone)delta=true;
                                        }else if(kind.equals("block_changed_ack")){
                                            var ack=(PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(response);
                                            if(ack.sequence()==31)denied=true;
                                            else if(ack.sequence()==32)placed=true;
                                        }
                                    }
                                    if(!denied||!placed||delta==rejectPlacement)throw new AssertionError("ordinary typed placement delta/ACK mismatch");
                                }
                                socket.shutdownOutput();
                                if(client.next()!=null)throw new AssertionError("unexpected actor packet after clean EOF");
                                result.complete(chunks.size());return;
                            }
                        }
                        default->{}
                    }
                }
                throw new AssertionError("declared pose actor did not publish all FULLs");
            }catch(Throwable failed){result.completeExceptionally(failed);}
        });
        return result;
    }
}
