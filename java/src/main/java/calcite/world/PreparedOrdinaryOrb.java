package calcite.world;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkDistanceManager;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.runtime.SavedDistanceOwner;
import calcite.runtime.WholeLevelTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** One verified, stationary admission's ordinary airborne orb on its actual world owner. */
public final class PreparedOrdinaryOrb {
    @FunctionalInterface interface Air { boolean at(int x,int y,int z); }
    private final Thread owner=Thread.currentThread();
    private final SavedWorldStart.Prepared prepared;
    private final OrdinaryOrbAnvil source;
    private final SavedDistanceOwner distances;
    private final AuthoritativeMovement player;
    private final Vec3 feet;
    private final Air air;
    private final ExperienceOrb orb;
    private final ExperienceOrb.World open;
    private double fallDistance;
    private Optional<CompoundTag> entity;
    private boolean listed,dirty,failed,sealed;
    private long lastTime=Long.MIN_VALUE;

    PreparedOrdinaryOrb(SavedWorldStart.Prepared prepared,OrdinaryOrbAnvil source,SavedDistanceOwner distances,
                        AuthoritativeMovement player,Vec3 feet,int entityId,Air air,int minimumY)throws IOException{
        this.prepared=prepared;this.source=source;this.distances=distances;this.player=player;this.feet=feet;this.air=air;
        var saved=source.orb();
        orb=ExperienceOrb.restoreAirborne(entityId,saved.uuid(),saved.yaw(),saved.position(),saved.motion(),
                saved.tickFields(),saved.noGravity());
        fallDistance=saved.fallDistance();
        entity=Optional.of(saved.original());
        open=new ExperienceOrb.World(){
            @Override public List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){return List.of();}
            @Override public int minimumY(){return minimumY;}
        };
        // The air model is valid only after checking the actual saved swept space.
        distances.preparedEntityReady(prepared,saved.section());
        requireStationary(player.snapshot());
        requireAir();
    }

    /** A ready decoded arrival is installed at pass end, not simulated on its first ready turn. */
    public void tick(WholeLevelTicks.Turn turn)throws IOException{
        check();
        try{
            if(!turn.level().active()||!prepared.orbDimension().equals(turn.level().id()))
                throw new ProtocolException("orb tick belongs to a different active saved level");
            requireStationary(player.snapshot());
            if(turn.gameTime()<lastTime||(turn.runsNormally()&&turn.gameTime()==lastTime))
                throw new ProtocolException("orb tick did not advance authoritative time");
            lastTime=turn.gameTime();
            if(entity.isEmpty())return;
            boolean ready=distances.preparedEntityReady(prepared,source.orb().section());
            if(ready&&listed&&turn.runsNormally()){
                requireAir();
                double beforeY=orb.position().y();
                var next=PreparedOrbRecord.tick(orb,entity.orElseThrow(),true,true,ChunkDistanceManager.ENTITY_LEVEL,
                        turn.gameTime(),open,List.of(),List.of());
                // The native body uses the difference of rounded positions, not pre-move velocity.
                double movedY=orb.position().y()-beforeY;
                if(movedY<0)fallDistance-=movedY;
                entity=next.entity().map(tag->{
                    var fields=new LinkedHashMap<>(tag.children());
                    fields.put("fall_distance",new DoubleTag(fallDistance));
                    return new CompoundTag(fields);
                });
                dirty=true;
            }
            listed=ready;
        }catch(IOException|RuntimeException invalid){failed=true;throw invalid;}
    }

    private void requireStationary(AuthoritativeMovement.Snapshot p)throws ProtocolException{
        if(!feet.equals(p.position())||!p.profile().equals(AuthoritativeMovement.Profile.SURVIVAL))
            throw new ProtocolException("orb owner requires the admitted stationary ordinary player");
    }

    private void requireAir()throws IOException{
        var b=orb.box();
        var v=orb.velocity();
        double dy=v.y()-(source.orb().noGravity()?0:ExperienceOrb.GRAVITY);
        var a=new Aabb(b.minX()+Math.min(0,v.x()),b.minY()+Math.min(0,dy),b.minZ()+Math.min(0,v.z()),
                b.maxX()+Math.max(0,v.x()),b.maxY()+Math.max(0,dy),b.maxZ()+Math.max(0,v.z())).inflate(1e-7,1e-7,1e-7);
        var chunk=source.orb().section();
        // No unverified chunk, fluid, block collision, merge, attraction or pickup can affect this tick.
        if(!chunk.equals(ChunkPos.containing(a.minX(),a.minZ()))||!chunk.equals(ChunkPos.containing(a.maxX(),a.maxZ())))
            throw new ProtocolException("orb motion leaves its prepared neighborhood");
        if(!(feet.x()<a.minX()-8||feet.x()>a.maxX()+8||feet.y()<a.minY()-8||feet.y()>a.maxY()+8||
                feet.z()<a.minZ()-8||feet.z()>a.maxZ()+8))
            throw new ProtocolException("orb motion is near enough to interact with the player");
        for(int x=(int)Math.floor(a.minX());x<=(int)Math.floor(a.maxX());x++)
            for(int y=(int)Math.floor(a.minY());y<=(int)Math.floor(a.maxY());y++)
                for(int z=(int)Math.floor(a.minZ());z<=(int)Math.floor(a.maxZ());z++)
                    if(!air.at(x,y,z))throw new ProtocolException("orb motion is outside the prepared open air");
    }

    OrdinaryOrbAnvil.Write freeze(AuthoritativeMovement.Snapshot end)throws IOException{
        check();requireStationary(end);
        var section=source.orb().section();
        if(dirty&&entity.isPresent()&&!(OrdinaryOrbSection.classify(section,new OrdinaryOrbSection.SavedSection(
                EntityChunkData.writeCurrent(section,List.of(entity.orElseThrow())))) instanceof OrdinaryOrbSection.Orb))
            throw new ProtocolException("saved orb would no longer reopen in its prepared profile");
        sealed=true;
        return dirty?new OrdinaryOrbAnvil.Write(source,entity):null;
    }

    private void check(){
        if(Thread.currentThread()!=owner||failed||sealed)
            throw new IllegalStateException("ordinary orb is outside its valid owner phase");
    }
}
