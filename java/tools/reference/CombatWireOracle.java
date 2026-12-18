package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEndPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEnterPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.WorldDataConfiguration;

public final class CombatWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var access = loadDamageRegistry();
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i=0;i<13;i++) {
                int n=in.readInt(); check(n>0&&n<512,"fixture length");
                byte[] b=in.readNBytes(n);check(b.length==n,"complete fixture");
                var body=Unpooled.wrappedBuffer(b);var encode=Unpooled.buffer();
                try {
                    var p=codec.decode(body);
                    switch(p) {
                        case ClientboundDamageEventPacket d -> damage(i,d);
                        case ClientboundHurtAnimationPacket h -> {
                            int expected=switch(i){
                                case 3 -> 0x80000000;
                                case 5 -> 0x7fc12345;
                                case 11 -> Float.floatToRawIntBits(-179.75f);
                                default -> throw new AssertionError("unexpected hurt animation");
                            };
                            check(h.id()==16384&&Float.floatToRawIntBits(h.yaw())==expected,"binary32 hurt yaw");
                        }
                        case ClientboundPlayerCombatEnterPacket ignored -> check(i==2||i==7,"enter/re-enter transition order");
                        case ClientboundPlayerCombatEndPacket ignored -> check(i==6||i==10,"end transition order");
                        case ClientboundPlayerCombatKillPacket d -> {
                            check(d.playerId()==16384,"death screen player ID");
                            if(i==9)check(d.message().getString().isEmpty(),"hidden death text still sends death screen");
                            else {
                                check(i==8&&d.message().getContents() instanceof TranslatableContents,"death text translation");
                                var c=(TranslatableContents)d.message().getContents();var a=c.getArgs();
                                check(c.getKey().equals("death.attack.player")&&a.length==2&&text(a[0]).equals("Nørth 🧭")
                                        &&text(a[1]).equals("Knight"),"localized key and original named arguments");
                            }
                        }
                        default -> throw new AssertionError("wrong combat packet type "+p);
                    }
                    codec.encode(encode,p);
                    check(!body.isReadable()&&Arrays.equals(b,ByteBufUtil.getBytes(encode)),"official exact frame "+i);
                } finally {body.release();encode.release();}
            }
            check(in.read()==-1,"all fixture bodies verified");
        }
        stdout.println("Official 26.4.1 combat: 13 exact bodies, genuine damage-type IDs and position precedence, signed yaw and localized death text.");
    }

    private static RegistryAccess.Frozen loadDamageRegistry() {
        var repository=ServerPacksSource.createVanillaTrustedRepository();
        var pair=new WorldLoader.PackConfig(repository,WorldDataConfiguration.DEFAULT,false,true).createResourceManager();
        try(var resources=pair.getSecond()) {
            var order=RegistryLayer.createRegistryAccess();
            var context=order.getAccessForLoading(RegistryLayer.WORLD);
            var damage=RegistryDataLoader.WORLD_REGISTRIES.stream()
                    .filter(r -> r.key().equals(Registries.DAMAGE_TYPE)).toList();
            check(damage.size()==1,"official damage type registry definition");
            var loaded=RegistryDataLoader.load(resources,TagLoader.buildUpdatedLookups(context,List.of()),damage,Runnable::run).join();
            return order.replaceFrom(RegistryLayer.WORLD,loaded).compositeAccess();
        }
    }
    private static void damage(int i,ClientboundDamageEventPacket d) {
        String kind=switch(i){
            case 0 -> "minecraft:generic";
            case 1,4 -> "minecraft:arrow";
            case 12 -> "minecraft:player_attack";
            default -> throw new AssertionError("unexpected damage body");
        };
        check(d.entityId()==16384&&d.sourceType().unwrapKey().orElseThrow().identifier().toString().equals(kind),
                "dynamic damage-type name for the sent ID");
        int cause=i==1?0:i==12?Integer.MAX_VALUE-1:-1;
        int direct=i==1||i==4?300:i==12?0:-1;
        check(d.sourceCauseId()==cause&&d.sourceDirectId()==direct,"separate optional source/entity IDs");
        if(i==1||i==12) {
            var pos=d.sourcePosition().orElseThrow();
            if (i==1)check(pos.x()==-10.25&&Double.doubleToRawLongBits(pos.y())==Long.MIN_VALUE&&pos.z()==72.125,
                    "position keeps negative signed zero");
            else check(pos.x()==.25&&pos.y()==-84&&pos.z()==-99,"second source point");
            var source=d.getSource(null); // Explicit coordinates need no Level/entity lookup.
            check(source.getEntity()==null&&source.getDirectEntity()==null&&source.sourcePositionRaw().equals(pos),
                    "client uses position rather than entity resolution when already present");
        } else check(d.sourcePosition().isEmpty(),"absent location");
    }
    private static String text(Object arg){ return arg instanceof Component c?c.getString():arg.toString(); }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
