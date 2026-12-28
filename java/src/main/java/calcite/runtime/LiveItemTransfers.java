package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.Vec3;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Player-owned handoff from a menu or held slot to the dimension's physical item store. */
public final class LiveItemTransfers {
    public record Toss(Vec3 position, Vec3 velocity) {
        public Toss { Objects.requireNonNull(position); Objects.requireNonNull(velocity); }
    }
    private final Thread owner=Thread.currentThread();
    private final LiveItemEntities entities;
    private final UUID player;
    private final Supplier<Toss> toss;
    public LiveItemTransfers(LiveItemEntities entities,UUID player,Supplier<Toss> toss){
        this.entities=Objects.requireNonNull(entities);this.player=Objects.requireNonNull(player);
        this.toss=Objects.requireNonNull(toss);
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("item transfer owner");}
    /** Reserve an item-use remainder before consuming its source. */
    Optional<LiveItemEntities.BlockDrops> prepareUseOverflow(Stack stack) {
        check();
        try{return entities.prepareUseOverflow(stack,Objects.requireNonNull(toss.get()));}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Reserve all stacks that could not be returned to a closing menu's inventory. */
    Optional<LiveItemEntities.BlockDrops> prepareMenuDrops(List<Stack> stacks) {
        check();
        try{return entities.prepareMenuDrops(stacks,Objects.requireNonNull(toss.get()));}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Virtual menu physical drop receipt: the current held column, player thrower and exact stack. */
    Optional<LiveItemEntities.PlayerMenuDrop> preparePlayerMenuDrop(Stack stack,StockPlayInventoryOwner source){
        check();if(stack==null)return Optional.empty();
        try{return entities.preparePlayerMenuDrop(player,stack,Objects.requireNonNull(toss.get()),source);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Caller removes the cursor only after this accepts its exact stack. */
    public boolean cursor(Stack stack){return cursor(stack,null);}
    boolean cursor(Stack stack,StockPlayInventoryOwner source){
        check();
        if(stack==null)return false;
        var at=Objects.requireNonNull(toss.get());
        try{return entities.dropMenuStock(player,stack,at.position(),at.velocity(),40,source).isPresent();}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Bind to InventoryMenu.World.commitSlotThrow. A rejected drop leaves the slot unchanged. */
    public boolean slot(InventoryMenu.World<Stack> menu,int slot,Stack before,Stack taken,Stack remainder){
        return slot(menu,slot,before,taken,remainder,null);
    }
    boolean slot(InventoryMenu.World<Stack> menu,int slot,Stack before,Stack taken,Stack remainder,
                 StockPlayInventoryOwner source){
        check();
        if(before==null||taken==null||!Objects.equals(menu.slot(slot),before)
                ||before.item()!=taken.item()||!before.patch().equals(taken.patch())
                ||taken.count()>before.count())return false;
        int left=before.count()-taken.count();
        if(left==0?remainder!=null:remainder==null||remainder.item()!=before.item()
                ||remainder.count()!=left||!remainder.patch().equals(before.patch()))return false;
        if(!cursor(taken,source))return false;
        menu.removeForPickupAll(slot,before,taken,remainder);
        menu.taken(slot,taken);
        return true;
    }
    /** Pinned native made_drop(thrown=false) arithmetic for a guest death cursor.
     * The caller provides the dead player's eye origin and existing gameplay RNG. */
    static Toss guestDeathCursor(Vec3 eye,float yaw,float pitch,java.util.random.RandomGenerator random){
        float rad=0.017453292f;
        float sx=calcite.game.AuthoritativeMovement.tableSin(pitch*rad),cx=calcite.game.AuthoritativeMovement.tableCos(pitch*rad);
        float sy=calcite.game.AuthoritativeMovement.tableSin(yaw*rad),cy=calcite.game.AuthoritativeMovement.tableCos(yaw*rad);
        float dir=random.nextFloat()*6.2831855f,spread=.02f*random.nextFloat();
        float a=random.nextFloat(),b=random.nextFloat();
        return new Toss(new Vec3(eye.x(),eye.y()-(double).3f,eye.z()),
                new Vec3((double)(-sy*cx*.3f)+StrictMath.cos(dir)*spread,
                        -sx*.3f+.1f+(a-b)*.1f,
                        (double)(cy*cx*.3f)+StrictMath.sin(dir)*spread));
    }

    /** Vanilla-style forward toss, with the player's eye-height origin supplied by the caller. */
    public static Toss forward(Vec3 origin,float yaw,float pitch,java.util.random.RandomGenerator random){
        double y=Math.toRadians(yaw),p=Math.toRadians(pitch);
        double spread=random.nextDouble()*Math.PI*2,amount=random.nextDouble()*.02;
        var velocity=new Vec3(-Math.sin(y)*Math.cos(p)*.3+Math.cos(spread)*amount,
                -Math.sin(p)*.3+.1+(random.nextDouble()-random.nextDouble())*.1,
                Math.cos(y)*Math.cos(p)*.3+Math.sin(spread)*amount);
        return new Toss(new Vec3(origin.x(),origin.y()-.3,origin.z()),velocity);
    }
}
