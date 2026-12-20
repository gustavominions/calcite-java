package calcite.runtime;

import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.VelocityForwarding;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Optional;

/** Recorded Play identity and options. It never grants a live verified receipt. */
final class ReplayAdmission {
    private ReplayAdmission() {}
    static byte[] encode(Result result){
        var w=new PacketWriter().uuid(result.profile().id()).string(result.profile().name(),16)
                .varInt(result.profile().properties().size());
        for(var p:result.profile().properties()){
            w.string(p.name(),32767).string(p.value(),32767).bool(p.signature()!=null);
            if(p.signature()!=null)w.string(p.signature(),32767);
        }
        w.byteArray(ConfigurationPackets.writeClientInformation(result.clientInformation()),65536)
                .bool(result.clientBrand().isPresent());
        result.clientBrand().ifPresent(b->w.string(b,32767));
        w.bool(result.acceptedAllKnownPacks()).bool(result.forwardedAddress().isPresent());
        result.forwardedAddress().ifPresent(a->{byte[] ip=a.ip().getAddress();w.byteArray(ip,16).varLong(a.scope());});
        return w.toByteArray();
    }
    static Result decode(byte[] bytes)throws ProtocolException{
        var r=new PacketReader(bytes);var id=r.uuid();String name=r.string(16);
        int n=r.count(16);var properties=new ArrayList<LoginPackets.Property>(n);
        for(int i=0;i<n;i++)properties.add(new LoginPackets.Property(r.string(32767),r.string(32767),r.bool()?r.string(32767):null));
        var info=ConfigurationPackets.readClientInformation(r.byteArray(65536));
        var brand=r.bool()?Optional.of(r.string(32767)):Optional.<String>empty();
        boolean packs=r.bool();Optional<VelocityForwarding.Address> address=Optional.empty();
        if(r.bool()){
            byte[] ip=r.byteArray(16);if(ip.length!=4&&ip.length!=16)throw new ProtocolException("invalid replay address");
            try{address=Optional.of(new VelocityForwarding.Address(InetAddress.getByAddress(ip),r.varLong()));}
            catch(UnknownHostException impossible){throw new ProtocolException("invalid replay address",impossible);}
        }
        r.finish();return new Result(new LoginPackets.Profile(id,name,properties),info,brand,packs,address);
    }
}
