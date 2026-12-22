package calcite.runtime;

import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.PlayClientInformationPacket;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Opt-in owner-thread client options for a placed player. No socket, recipients, profile
 * authentication or restart state: an admitted owner supplies the trusted profile and established view.
 */
public final class PlayClientOptions {
    private static final int HAND=1, SKIN=2, HAT=64;
    private static final int HAND_SLOT=15, SKIN_SLOT=16, HUMANOID_ARM=42;
    private final Thread owner=Thread.currentThread();
    private final PlayerChunkView view;
    private final int entityId;
    private final Optional<UUID> profile;
    private ClientInformation current;
    private int dirty;
    private int lastForcedRequest;

    public record ViewTick(PlayerChunkView.Delta tracking, OptionalInt newForcedRequest) {}

    /**
     * Options and view already applied by join. lastForcedRequest is the original tracker's
     * last logged request (-1 before the first forced tracking); the wire cannot set it directly.
     */
    public PlayClientOptions(ClientInformation applied,int entityId,Optional<UUID> trustedProfile,
                             PlayerChunkView establishedView,int lastForcedRequest){
        current=Objects.requireNonNull(applied);
        profile=Objects.requireNonNull(trustedProfile);
        view=Objects.requireNonNull(establishedView);
        if(view.layout().isEmpty())throw new IllegalArgumentException("the owner's view must already be established");
        if(lastForcedRequest<Byte.MIN_VALUE||lastForcedRequest>Byte.MAX_VALUE)
            throw new IllegalArgumentException("last recorded request is outside signed byte range");
        this.entityId=entityId;
        this.lastForcedRequest=lastForcedRequest;
    }

    public ClientInformation information(){checkOwner();return current;}

    /**
     * Accept one complete request. The optional hat-only action is immediate; no active
     * radius or metadata packet changes here. The caller selects authorized recipients.
     */
    public Optional<PlayPlayerListPacket.Update> accept(byte[] packet)throws ProtocolException{
        checkOwner();
        var next=PlayClientInformationPacket.read(packet);
        boolean hatChanged=((current.modelCustomisation()^next.modelCustomisation())&HAT)!=0;
        dirty|=appearanceChanges(current,next);
        current=next;
        if(!hatChanged||profile.isEmpty())return Optional.empty();
        // The HAT mask encodes only this trusted UUID and the new bit; all other entry fields are ignored.
        var entry=new PlayPlayerListPacket.Entry(profile.get(),"",List.of(),Optional.empty(),
                PlayJoinPackets.GameMode.SURVIVAL,false,0,Optional.empty(),0,(next.modelCustomisation()&HAT)!=0);
        return Optional.of(new PlayPlayerListPacket.Update(PlayPlayerListPacket.HAT,List.of(entry)));
    }

    /**
     * Run at chunk tracking, not packet ingress. The existing bounded tracker applies the latest
     * signed request; no ChunkCacheRadius packet is sent for an ordinary client-only change.
     */
    public ViewTick trackAtTick(ChunkPos center,boolean alive,int configuredServerView,int configuredForcedView){
        checkOwner();
        int forced=configuredForcedView>0?Math.clamp(configuredForcedView,2,1024):0;
        int server=Math.clamp(configuredServerView,2,PlayerChunkView.VANILLA_MAX_VIEW);
        int requested=current.viewDistance();
        int radius=PlayerChunkView.negotiatedRadius(requested,server,forced);
        var movement=view.track(new PlayerChunkView.View(center,radius),alive);
        if(forced>0&&requested!=lastForcedRequest){
            lastForcedRequest=requested;
            return new ViewTick(movement,OptionalInt.of(requested));
        }
        return new ViewTick(movement,OptionalInt.empty());
    }

    /**
     * Run at the entity owner's dirty-data flush. Changed-then-restored slots are still dirty
     * until this drain, and are emitted in metadata index order with their final values.
     */
    public Optional<PlayEntityMetadata.Update> takeDirtyMetadata(){
        checkOwner();
        if(dirty==0)return Optional.empty();
        var fields=appearanceFields(current,dirty);
        dirty=0;
        return Optional.of(new PlayEntityMetadata.Update(entityId,fields));
    }

    static int appearanceChanges(ClientInformation before,ClientInformation after){
        return (before.mainHand()==after.mainHand()?0:HAND)|
                (before.modelCustomisation()==after.modelCustomisation()?0:SKIN);
    }

    static List<PlayEntityMetadata.Field> appearanceFields(ClientInformation current,int dirty){
        if(dirty==0)return List.of();
        var fields=new ArrayList<PlayEntityMetadata.Field>(2);
        if((dirty&HAND)!=0){
            fields.add(new PlayEntityMetadata.Field(HAND_SLOT,
                    new PlayEntityMetadata.IntegerField(HUMANOID_ARM,current.mainHand().ordinal())));
        }
        if((dirty&SKIN)!=0){
            fields.add(new PlayEntityMetadata.Field(SKIN_SLOT,new PlayEntityMetadata.Tiny((byte)current.modelCustomisation())));
        }
        return List.copyOf(fields);
    }

    private void checkOwner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("client options are coordinator-owned");
    }
}
