package calcite.runtime;
import calcite.game.*;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.Predicate;

public final class LiveMovementFirstContactTest {
    public static void main(String[] args)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1();
        int stone=registry.blockStates().decode(new StringTag("minecraft:stone"));
        var first=new BlockPos(0,0,0);var second=new BlockPos(1,0,0);
        var calls=new ArrayList<BlockPos>();
        var geometry=new LiveMovementGeometry(at->{calls.add(at);
            return OptionalInt.of(at.equals(first)||at.equals(second)?stone:0);},
                MovementShapeCatalog.builtin(),BlockRaycast.Border.widest(),-64,320);
        var area=new Aabb(0,0,0,2,1,1);
        var old=new Aabb(0,0,0,1,1,1);
        var query=MovementCollisionWorld.Query.PLACEMENT;
        var all=geometry.blocks(null,area,query);
        var fullReads=List.copyOf(calls);
        if(all.size()!=2||!all.getFirst().block().equals(first)||!all.getLast().block().equals(second))
            throw new AssertionError("fixture contact order");
        calls.clear();
        if(!geometry.anyBlockContact(null,area,query,c->true)||!calls.equals(fullReads.subList(0,fullReads.indexOf(first)+1)))
            throw new AssertionError("first contact did not stop at its exact read prefix");
        int firstReads=calls.size();
        calls.clear();
        Predicate<BodyKinematics.Contact> newContact = c->c.shape().boxes().stream().noneMatch(box->ShapeCollision.meets(box,old));
        if(!geometry.anyBlockContact(null,area,query,newContact)||!calls.equals(fullReads.subList(0,fullReads.indexOf(second)+1)))
            throw new AssertionError("old contact incorrectly stopped new-contact query");
        calls.clear();
        if(geometry.anyBlockContact(null,area,query,c->false)||!calls.equals(fullReads))
            throw new AssertionError("miss did not visit the complete original prefix");
        calls.clear();
        var collision=new MovementCollisionWorld(geometry);
        var movement=new AuthoritativeMovement(collision,new Vec3(.5,0,.5),new AuthoritativeMovement.Angles(0,0));
        if(collision.boxFree(movement.snapshot(),area)||calls.size()!=firstReads)
            throw new AssertionError("actual collision boolean eagerly gathered all contacts");
        System.out.println("full reads="+fullReads.size()+"; first-hit reads="+firstReads+"; new-contact and miss exact");
    }
}
