package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Protocol 779 explosion visual, including ordered, weighted block particles and optional sound. */
public final class PlayExplosionPackets {
    private static final int ID=PlayPacketSupport.id(PacketRegistry.Direction.CLIENTBOUND,"explode");
    private static final int MAX_PARTICLES=65_536;
    private PlayExplosionPackets(){}
    public record Center(double x,double y,double z){}
    public record Weighted(PlayParticlePackets.Particle particle,float scaling,float speed,int weight){
        public Weighted {Objects.requireNonNull(particle);}
    }
    public record Blast(Center center,float radius,int blockCount,Optional<PlayParticlePackets.Particle> particle,
                        Optional<PlaySoundPackets.Holder> sound,List<Weighted> blockParticles){
        public Blast {
            Objects.requireNonNull(center);Objects.requireNonNull(particle);Objects.requireNonNull(sound);
            blockParticles=List.copyOf(blockParticles);
            if(blockParticles.size()>MAX_PARTICLES)throw new IllegalArgumentException("too many explosion particles");
        }
        public byte[] encode()throws ProtocolException {
            var w=new PacketWriter().varInt(ID).f64(center.x()).f64(center.y()).f64(center.z()).f32(radius).i32(blockCount)
                    .bool(particle.isPresent());
            if(particle.isPresent())writeParticle(w,particle.get());
            w.bool(sound.isPresent());
            if(sound.isPresent()){stockSound(sound.get());PlaySoundPackets.writeHolder(w,sound.get());}
            w.varInt(blockParticles.size());
            for(var row:blockParticles) {
                writeParticle(w,row.particle());
                w.f32(row.scaling()).f32(row.speed()).varInt(row.weight());
                if(w.size()>PlayPacketSupport.MAX_PAYLOAD)throw new ProtocolException("explosion over budget");
            }
            return PlayPacketSupport.finish(w);
        }
    }

    private static void stockSound(PlaySoundPackets.Holder sound)throws ProtocolException {
        if(sound instanceof PlaySoundPackets.Registered registered&&registered.registryId()>=ScalarItemStacks.builtin().stockSoundCount())
            throw new ProtocolException("unbound explosion sound registry ID");
    }
    private static void writeParticle(PacketWriter w,PlayParticlePackets.Particle p)throws ProtocolException {
        w.varInt(p.type().ordinal());PlayParticlePackets.writeOptions(w,p.options());
    }
    /** Walk item templates before individual particle boundaries are lost; leave every other option in place. */
    public static void visitItems(byte[] bytes,PlayParticlePackets.ItemOptionReader item)throws ProtocolException {
        var r=PlayPacketSupport.expect(bytes,ID);r.bytes(32);
        if(r.bool())PlayParticlePackets.visitItemOption(r,item);
        if(r.bool())stockSound(PlaySoundPackets.readHolder(r));
        int n=PlayPacketSupport.count(r,MAX_PARTICLES,10);
        for(int i=0;i<n;i++){
            PlayParticlePackets.visitItemOption(r,item);r.i32();r.i32();r.varInt();
        }
        r.finish();
    }
    public static Blast decode(byte[] bytes)throws ProtocolException {return parse(bytes,null);}

    @FunctionalInterface public interface StateMap { int map(int server)throws ProtocolException; }

    /** Rewrites only known block state option spans; direct sound names, floats, weights and all other bytes stay intact. */
    public static byte[] projectStates(byte[] bytes,StateMap map)throws ProtocolException {
        var patch=new Patch(bytes,Objects.requireNonNull(map));
        parse(bytes,patch);return patch.result();
    }
    private static final class Patch {
        final byte[] source;final StateMap map;int copied;ByteArrayOutputStream out;
        Patch(byte[] bytes,StateMap map){source=bytes;this.map=map;}
        void state(int start,int end,int id)throws ProtocolException {
            int value=map.map(id);
            if(value==id)return;
            if(value<0)throw new ProtocolException("negative mapped state");
            if(out==null)out=new ByteArrayOutputStream(source.length);
            out.write(source,copied,start-copied);
            while((value&~127)!=0){out.write((value&127)|128);value>>>=7;}
            out.write(value);copied=end;
        }
        byte[] result()throws ProtocolException {
            if(out==null)return source;
            if(out.size()>PlayPacketSupport.MAX_PAYLOAD-(source.length-copied))throw new ProtocolException("mapped explosion over budget");
            out.write(source,copied,source.length-copied);return out.toByteArray();
        }
    }
    private static PlayParticlePackets.Particle readParticle(PacketReader r,Patch patch)throws ProtocolException {
        int id=r.varInt();
        var type=PlayParticlePackets.Type.byId(id).orElseThrow(()->new ProtocolException("unknown explosion particle layout "+id));
        int start=r.position();
        var options=PlayParticlePackets.readOptions(r,type.layout());
        if(patch!=null&&options instanceof PlayParticlePackets.Block b)patch.state(start,r.position(),b.state());
        if(patch!=null&&options instanceof PlayParticlePackets.ItemTemplate item&&!item.stack().patch().isEmpty())
            throw new ProtocolException("explosion particle requires a component view");
        return new PlayParticlePackets.Particle(type,options);
    }
    private static Blast parse(byte[] bytes,Patch patch)throws ProtocolException {
        var r=PlayPacketSupport.expect(bytes,ID);
        var center=new Center(r.f64(),r.f64(),r.f64());float radius=r.f32();int count=r.i32();
        var particle=r.bool()?Optional.of(readParticle(r,patch)):Optional.<PlayParticlePackets.Particle>empty();
        var sound=r.bool()?Optional.of(PlaySoundPackets.readHolder(r)):Optional.<PlaySoundPackets.Holder>empty();
        if(sound.isPresent())stockSound(sound.get());
        int n=PlayPacketSupport.count(r,MAX_PARTICLES,10);
        var rows=new ArrayList<Weighted>(Math.min(n,1024));
        for(int i=0;i<n;i++)rows.add(new Weighted(readParticle(r,patch),r.f32(),r.f32(),r.varInt()));
        r.finish();
        return new Blast(center,radius,count,particle,sound,rows);
    }
}
