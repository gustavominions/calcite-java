package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.UUID;

/** ABI entity facts captured by the live owner at the callback boundary. */
public record CalciteV1EntitySnapshot(long entity,int type,UUID uuid,double x,double y,double z,
                                      double vx,double vy,double vz,float yaw,float pitch,float health,int flags) {
    public CalciteV1EntitySnapshot {
        if(!new CalciteV1.Handle(entity).isKind(2)||type<0)throw new IllegalArgumentException("invalid entity snapshot");
        Objects.requireNonNull(uuid);
    }
    byte[] bytes() {
        var out=ByteBuffer.allocate(96).order(ByteOrder.LITTLE_ENDIAN);
        write(out);return out.array();
    }
    void write(ByteBuffer out) {
        long kind=CalciteV1.Handle.make(6,Integer.toUnsignedLong(type),3).raw();
        out.putLong(entity).putLong(kind)
                .putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits())
                .putDouble(x).putDouble(y).putDouble(z).putDouble(vx).putDouble(vy).putDouble(vz)
                .putFloat(yaw).putFloat(pitch).putFloat(health).putInt(flags);
    }
}
