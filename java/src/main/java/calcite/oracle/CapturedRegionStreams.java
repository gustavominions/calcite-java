package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PacketReader;
import calcite.world.CommandSnbtPrefix;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Bounded inline region codestreams, never opening sidecars or paths from a fixture. */
final class CapturedRegionStreams {
    private static final int MAX_RAW=65_536, MAX_INFLATED=1_048_576;
    private static final NbtCodec.Limits LIMITS=new NbtCodec.Limits(64,65_536,MAX_INFLATED,262_144);
    private static final String REPORTED="net.minecraft.nbt.ReportedNbtException: Loading NBT data";
    private static final String ROOT="java.io.IOException: Root tag must be a named compound tag";
    record Raw(CompoundTag data,String failure,Integer invalidCodec,boolean canShow) {}
    record Capture(List<Map<String,Object>> rows,Map<Integer,Raw> raw) {}

    private CapturedRegionStreams() {}

    static Capture read(List<?> chunks) {
        if (chunks.size()>64) throw outside();
        var rows=new TreeMap<Integer,Map<String,Object>>();
        var streams=new HashMap<Integer,Raw>();
        int total=0;
        for (Object object:chunks) {
            if (!(object instanceof Map<?,?> row) || !(row.get("x") instanceof Long x) || !(row.get("z") instanceof Long z)
                    || x<0 || x>=32 || z<0 || z>=32) throw outside();
            int index=(int)(x+32*z);
            if (rows.containsKey(index)) throw outside();
            if (row.keySet().equals(Set.of("x","z","snbt")) && row.get("snbt") instanceof String snbt
                    && snbt.length()<=65_536) {
                rows.put(index,Map.of("x",x,"z",z,"snbt",CommandSnbtPrefix.print(PostLayoutFileFixOracle.compound(snbt))));
            } else if (row.keySet().equals(Set.of("x","z","raw")) && row.get("raw") instanceof String value
                    && value.length()<=MAX_RAW) {
                byte[] bytes;
                try { bytes=Base64.getDecoder().decode(value); }
                catch (IllegalArgumentException invalid) { throw outside(); }
                total += bytes.length;
                if (bytes.length==0 || total>MAX_RAW) throw outside();
                Raw raw=decode(bytes);
                streams.put(index,raw);
                rows.put(index,raw.canShow()?Map.of("x",x,"z",z,"snbt",CommandSnbtPrefix.print(raw.data()))
                        :Map.of("x",x,"z",z,"unreadable",true));
            } else throw outside();
        }
        return new Capture(List.copyOf(rows.values()),Map.copyOf(streams));
    }

    private static Raw decode(byte[] stored) {
        int codec=Byte.toUnsignedInt(stored[0]);
        if (codec==4 || codec==127 || (codec&128)!=0) throw outside();
        if (codec!=1 && codec!=2 && codec!=3) return new Raw(null,null,codec,false);
        var bytes=new ByteArrayOutputStream();
        String cut=null;
        var raw=new ByteArrayInputStream(stored,1,stored.length-1);
        if (codec==3) bytes.writeBytes(raw.readAllBytes());
        else {
            try (var in=codec==1?new GZIPInputStream(raw):new InflaterInputStream(raw)) {
                byte[] chunk=new byte[4096];
                for (int bytesRead;(bytesRead=in.read(chunk))!=-1;) {
                    if (bytes.size()+bytesRead>MAX_INFLATED) throw outside();
                    bytes.write(chunk,0,bytesRead);
                }
            } catch (IOException compressed) {
                cut=compressed.toString();
            }
        }
        var data=bytes.toByteArray();
        if (data.length==0 || (data[0]!=0 && (data.length<3
                || 3+((Byte.toUnsignedInt(data[1])<<8)|Byte.toUnsignedInt(data[2]))>data.length)))
            return new Raw(null,cut==null?"java.io.EOFException":cut,null,false);
        try {
            var tag=NbtCodec.readNamedPrefix(new PacketReader(data),LIMITS).tag();
            if (!(tag instanceof CompoundTag root)) return new Raw(null,ROOT,null,false);
            return new Raw(root,null,null,cut==null);
        } catch (IOException malformed) {
            return new Raw(null,REPORTED,null,false);
        }
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the bounded inline region streams");
    }
}
