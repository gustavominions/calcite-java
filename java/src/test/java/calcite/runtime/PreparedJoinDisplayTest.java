package calcite.runtime;

import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ProtocolException;
import calcite.wire.StatusIcon;
import calcite.wire.WireServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PreparedJoinDisplayTest {
    private static final String PNG="iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAAAZUlEQVR42u3QQREAAAQAMGGEE0tTcjh7rMAiq+ezECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAu5bRc+x/6haMUUAAAAASUVORK5CYII=";
    private static final UUID ID=new UUID(501,827);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(ID,"PreparedPlayer",
            List.of(new LoginPackets.Property("textures","fixture","sample")));
    private static final PlayJoinPackets.GameMode MODE=PlayJoinPackets.GameMode.SURVIVAL;

    public static void main(String[] args)throws Exception {
        var advertised=new WireServer.Status(1,0,"Pátio \"Calx\"",List.of(),
                Optional.of(StatusIcon.fromPng(Base64.getDecoder().decode(PNG))),false,"");
        var statusJson=advertised.json();
        var hat=PreparedJoinDisplay.freshSolo(advertised,acknowledged(64),placed(ID),37);
        var noHat=PreparedJoinDisplay.freshSolo(advertised,acknowledged(2),placed(ID),37);
        var serverData=PlayJoinBootstrap.writeServerData(hat.serverData());
        var others=PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,hat.others()));
        try(var fixture=Objects.requireNonNull(PreparedJoinDisplayTest.class.getResourceAsStream("/wire/prepared-join-display-779.hex"))) {
            var pinned=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            expect(pinned,List.of(serverData,others,tab(hat.self()),tab(noHat.self())).stream().map(HexFormat.of()::formatHex).toList());
        }
        var decoded=PlayJoinBootstrap.readServerData(serverData);
        expect(new NbtCodec.StringTag(advertised.description()),decoded.motd());
        expect(PNG,Base64.getEncoder().encodeToString(decoded.icon().orElseThrow()));
        expect(true,statusJson.contains("data:image/png;base64,"+PNG));
        hat.serverData().icon().orElseThrow()[0]=0;
        expect(PNG,Base64.getEncoder().encodeToString(hat.serverData().icon().orElseThrow()));
        expect(statusJson,advertised.json());
        expect(Optional.empty(),new WireServer.Status(1,0,"No icon").playServerData().icon());
        expect(true,hat.self().hat());
        expect(false,noHat.self().hat());
        expect(PROFILE.properties(),hat.self().properties());
        try {
            PreparedJoinDisplay.freshSolo(advertised,acknowledged(64),placed(new UUID(501,828)),37);
            throw new AssertionError("foreign placement supplied join display");
        }catch(ProtocolException refused) {
            expect("prepared tab player differs from placement",refused.getMessage());
        }
        System.out.println("Prepared join display: advertised MOTD/icon, one-player tab, final hat option match 4 Calx bodies");
    }

    private static Result acknowledged(int mask) {
        var settings=new ConfigurationPackets.ClientInformation("pt_br",(byte) 2,ConfigurationPackets.ChatVisibility.FULL,
                true,mask,ConfigurationPackets.MainHand.RIGHT,false,false,ConfigurationPackets.ParticleStatus.ALL);
        return new Result(PROFILE,settings,Optional.empty(),true);
    }

    private static PlayerPlacement.Join placed(UUID id) {
        return new PlayerPlacement.Join(id,17,"minecraft:overworld",new Position(8.5,64,8.5),new Rotation(90,0),MODE,
                Optional.empty(),0,PlayJoinPackets.Abilities.of(MODE),true,new NbtCodec.CompoundTag(Map.of()));
    }

    private static byte[] tab(PlayPlayerListPacket.Entry entry)throws IOException {
        return PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,List.of(entry)));
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
