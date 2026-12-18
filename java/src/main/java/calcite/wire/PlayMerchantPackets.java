package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 merchant offers, select request and a detached component-free payment preview. */
public final class PlayMerchantPackets {
    private static final int OFFERS=id(CLIENTBOUND,"merchant_offers"), SELECT=id(SERVERBOUND,"select_trade");
    private static final int MAX_OFFERS=1024;
    private PlayMerchantPackets() {}

    /** Caller-resolved stock item and positive quantity. Empty costs/results are not offers. */
    public record ItemCount(int itemId,int count) {
        public ItemCount {
            if(itemId<=0 || count<=0)throw new IllegalArgumentException("Invalid merchant stack");
        }
    }

    /** Offers here have no exact component predicates or result patches. */
    public record Offer(ItemCount first,ItemCount product,Optional<ItemCount> second,
                        int uses,int maxUses,int experience,int specialPrice,float multiplier,int demand) {
        public Offer {
            Objects.requireNonNull(first); Objects.requireNonNull(product); Objects.requireNonNull(second);
        }

        public boolean outOfStock(){return uses>=maxUses;}
    }

    public record Offers(int containerId,List<Offer> entries,int level,int experience,
                         boolean showProgress,boolean canRestock) {
        public Offers { entries=List.copyOf(entries); }
    }

    /** Signed on the wire, not an authorization to select an offer or move items. */
    public record Select(int index) {}

    /** An active out-of-stock hint can coexist with an empty result. */
    public record Preview(OptionalInt activeOffer,Optional<ItemCount> product) {}

    /** Producing the event for an already validated merchant menu, not validating the menu. */
    public static Optional<Offers> presentation(int containerId,List<Offer> entries,int level,int xp,boolean villager) {
        return entries.isEmpty()?Optional.empty():Optional.of(new Offers(containerId,entries,level,xp,villager,villager));
    }

    public static byte[] writeSelect(Select value){return new PacketWriter(6).varInt(SELECT).varInt(value.index()).toByteArray();}

    public static Select readSelect(byte[] body)throws ProtocolException{
        var r=expect(body,SELECT);
        var value=new Select(r.varInt());
        r.finish();
        return value;
    }

    public static byte[] writeOffers(Offers value)throws ProtocolException{
        if(value.containerId()<0 || value.entries().size()>MAX_OFFERS)throw new ProtocolException("Merchant header exceeds bounds");
        var w=new PacketWriter().varInt(OFFERS).varInt(value.containerId()).varInt(value.entries().size());
        for(Offer offer:value.entries()){
            writeCost(w,offer.first());
            w.varInt(offer.product().count()).varInt(offer.product().itemId()).varInt(0).varInt(0);
            w.bool(offer.second().isPresent());
            offer.second().ifPresent(cost->writeCost(w,cost));
            w.bool(offer.outOfStock()).i32(offer.uses()).i32(offer.maxUses()).i32(offer.experience())
                    .i32(offer.specialPrice()).f32(offer.multiplier()).i32(offer.demand());
        }
        return finish(w.varInt(value.level()).varInt(value.experience()).bool(value.showProgress()).bool(value.canRestock()));
    }

    public static Offers readOffers(byte[] body)throws ProtocolException{
        var r=expect(body,OFFERS);
        int id=r.varInt();
        if(id<0)throw new ProtocolException("Negative merchant container ID");
        int n=count(r,MAX_OFFERS,33);
        var entries=new ArrayList<Offer>(n);
        for(int i=0;i<n;i++){
            var first=readCost(r);
            int resultCount=r.varInt(), resultId=r.varInt();
            var product=stockItem(resultId,resultCount);
            if(r.varInt()!=0||r.varInt()!=0)throw new ProtocolException("Merchant result patch needs a component codec");
            var second=r.bool()?Optional.of(readCost(r)):Optional.<ItemCount>empty();
            boolean exhausted=r.bool();
            var offer=new Offer(first,product,second,r.i32(),r.i32(),r.i32(),r.i32(),r.f32(),r.i32());
            if(exhausted!=offer.outOfStock())throw new ProtocolException("Noncanonical merchant stock flag");
            entries.add(offer);
        }
        var value=new Offers(id,entries,r.varInt(),r.varInt(),r.bool(),r.bool());
        r.finish();
        return value;
    }

    private static void writeCost(PacketWriter w,ItemCount value){w.varInt(value.itemId()).varInt(value.count()).varInt(0);}

    private static ItemCount readCost(PacketReader r)throws ProtocolException{
        var value=stockItem(r.varInt(),r.varInt());
        if(r.varInt()!=0)throw new ProtocolException("Merchant cost predicate needs a component codec");
        return value;
    }

    private static ItemCount stockItem(int id,int count)throws ProtocolException{
        if(id<=0 || count<=0)throw new ProtocolException("Empty or invalid merchant item");
        return new ItemCount(id,count);
    }

    /** First-cost display arithmetic only; the caller resolves the stock item's actual stack limit. */
    public static int firstCost(Offer offer,int maxStackSize){
        if(maxStackSize<1 || !Float.isFinite(offer.multiplier()))throw new IllegalArgumentException("Unsupported merchant price inputs");
        // Original uses a signed int product, binary32 multiplication, floor, then integer clamp.
        // Limit this preview to non-overflowing inputs; raw wire values remain representable.
        int demandScaled=Math.multiplyExact(offer.first().count(),offer.demand());
        double floor=Math.floor((float)demandScaled*offer.multiplier());
        int surcharge=Math.max(0,(int)floor);
        int raw=Math.addExact(Math.addExact(offer.first().count(),surcharge),offer.specialPrice());
        return Math.max(1,Math.min(maxStackSize,raw));
    }

    /**
     * MerchantContainer.updateSellItem for a fresh detached view: normalize an empty first slot,
     * honor a strictly positive in-range hint, otherwise scan, then try swapped payments if needed.
     * Never consumes ingredients, grants a result, moves inventory, or changes an offer.
     */
    public static Preview preview(List<Offer> entries,int hint,Optional<ItemCount> first,Optional<ItemCount> second,
                                  IntUnaryOperator stackLimit){
        if(first.isEmpty()){
            first=second;
            second=Optional.empty();
        }
        if(first.isEmpty()||entries.isEmpty())return new Preview(OptionalInt.empty(),Optional.empty());
        int picked=matching(entries,hint,first,second,stackLimit);
        int active=-1;
        if(picked<0||entries.get(picked).outOfStock()){
            active=picked;
            picked=matching(entries,hint,second,first,stackLimit);
        }
        if(picked>=0 && !entries.get(picked).outOfStock())return new Preview(OptionalInt.of(picked),Optional.of(entries.get(picked).product()));
        return new Preview(active<0?OptionalInt.empty():OptionalInt.of(active),Optional.empty());
    }

    private static int matching(List<Offer> entries,int hint,Optional<ItemCount> a,Optional<ItemCount> b,IntUnaryOperator limit){
        if(hint>0 && hint<entries.size())return satisfies(entries.get(hint),a,b,limit)?hint:-1;
        for(int i=0;i<entries.size();i++)if(satisfies(entries.get(i),a,b,limit))return i;
        return -1;
    }

    private static boolean satisfies(Offer offer,Optional<ItemCount> a,Optional<ItemCount> b,IntUnaryOperator limit){
        if(a.isEmpty() || a.orElseThrow().itemId()!=offer.first().itemId()
                || a.orElseThrow().count()<firstCost(offer,limit.applyAsInt(offer.first().itemId())))return false;
        if(offer.second().isEmpty())return b.isEmpty();
        var other=offer.second().orElseThrow();
        return b.isPresent() && b.orElseThrow().itemId()==other.itemId() && b.orElseThrow().count()>=other.count();
    }
}
