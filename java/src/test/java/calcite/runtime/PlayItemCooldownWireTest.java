package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.BodyKinematics;
import calcite.game.MovementCollisionWorld;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.PlayItemUsePackets.Cooldown;
import calcite.wire.ProtocolException;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PlayItemCooldownWireTest {
    public static void main(String[] args)throws Exception{
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayItemCooldownWireTest.class.getResourceAsStream("/wire/item-cooldown-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        var nativePackets=List.of(new Cooldown("minecraft:apple",2),new Cooldown("fixture:meal/red",2),
                new Cooldown("fixture:meal/blue",300),new Cooldown("minecraft:apple",0),
                new Cooldown("fixture:meal/red",0),new Cooldown("fixture:meal/blue",0));
        equal(nativeBodies.size(),nativePackets.size());
        var saved=new CompoundTag(Map.of("Fire",new IntTag(-20),"fall_distance",new IntTag(0),"FallDistance",new IntTag(0)));
        var inventory=new StockPlayInventoryOwner(saved,0,()->true);
        var vitals=new StockPlayVitals(saved);
        var sent=new ArrayList<byte[]>();
        var world=new LiveStockItemUseWorld(inventory,vitals,1,sent::add);
        var geometry=new MovementCollisionWorld.Geometry(){
            @Override public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb a,MovementCollisionWorld.Query q){
                return List.of();
            }
            @Override public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos pos){return true;}
        };
        var movement=new AuthoritativeMovement(new MovementCollisionWorld(geometry),new Vec3(.5,64,.5),
                new AuthoritativeMovement.Angles(0,0));
        var ingress=new PlayItemUseIngress(world,new PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true),null);
        ingress.attach();
        for(var packet:nativePackets.subList(0,3)){
            world.cooldowns().add(packet.group(),packet.ticks());
            world.cooldownStarted(packet.group(),packet.ticks());
        }
        ingress.tick();equal(sent.size(),3);
        ingress.tick();equal(sent.size(),5);
        for(int tick=2;tick<299;tick++)ingress.tick();
        equal(sent.size(),5);
        ingress.tick();equal(sent.size(),6);
        ingress.tick();equal(sent.size(),6);
        ingress.close();
        for(int i=0;i<nativeBodies.size();i++){
            byte[] actual=sent.get(i),nativeBody=nativeBodies.get(i);
            equal(HexFormat.of().formatHex(actual),HexFormat.of().formatHex(nativeBody));
            equal(PlayItemUsePackets.readCooldown(actual),nativePackets.get(i));
            for(int n=0;n<actual.length;n++)rejected(Arrays.copyOf(actual,n));
            rejected(Arrays.copyOf(actual,actual.length+1));
        }
        equal(PlayItemUsePackets.readCooldown(PlayItemUsePackets.writeCooldown("apple",2)),nativePackets.getFirst());
        int id=new PacketReader(nativeBodies.getFirst()).varInt();
        rejected(new PacketWriter().varInt(id).string("minecraft:in valid",32767).varInt(3).toByteArray());
        rejected(new PacketWriter().varInt(id+1).string("minecraft:apple",32767).varInt(3).toByteArray());
        System.out.println("Item cooldown: 6 exact native bodies, admitted owner start/expiry order, no duplicate ends");
    }
    private static void rejected(byte[] malformed)throws Exception{
        try{PlayItemUsePackets.readCooldown(malformed);throw new AssertionError("accepted malformed cooldown");}
        catch(ProtocolException expected){}
    }
    private static void equal(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
}
