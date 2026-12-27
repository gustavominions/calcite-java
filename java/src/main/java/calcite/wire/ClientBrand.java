package calcite.wire;

import java.util.Objects;
import java.util.Optional;

/** CAL-3047: one brand per authenticated configuration/play listener leg.
 * A new registry-configuration leg accepts a new brand; prior presentation
 * metadata may remain available until the client supplies that value. */
public final class ClientBrand {
    private Optional<String> value;
    private boolean seen;

    public ClientBrand(Optional<String> retained,boolean seen) {
        value=Objects.requireNonNull(retained);
        if(seen&&retained.isEmpty())throw new IllegalArgumentException("seen brand must have a value");
        this.seen=seen;
    }
    public Optional<String> value(){return value;}
    public boolean seen(){return seen;}

    public void accept(byte[] payload)throws ProtocolException {
        if(seen)throw ClientDebugDiagnostics.rejected("Brand already set to "+value.orElseThrow());
        var reader=new PacketReader(payload);
        String next=reader.string(32767);reader.finish();
        value=Optional.of(next);seen=true;
    }
}
