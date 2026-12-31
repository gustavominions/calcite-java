package calcite.world;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** The native stock Catalog: named configured and placed features (and named
 * state providers) belong to one detached generation context. Inline objects
 * have independent identities, even when their JSON happens to be equal. */
final class StockFeatureCatalog {
    private final FeatureFacts facts;
    private final CarverProviders.Bounds bounds;
    private final FeaturePredicates predicates;
    private final FeatureProviders providers;
    private final Supplier<StockStructureTemplates> templates;
    private final boolean concrete;
    private final StockStructureTemplates concreteTemplates;
    private final Map<StockStructureTemplates,StockFeatureCatalog> otherTemplates=new IdentityHashMap<>();

    private record NamedPlaced(PlacedBlockFeature placed,int depth){}
    private record NamedFeature(Configured feature,int depth){}
    private final Map<String,NamedPlaced> placedIds=new HashMap<>();
    private final Map<String,NamedFeature> featureIds=new HashMap<>();
    private int placedCount,featureCount;

    // The native readers append a holder only after its children have decoded.
    // Keep the relative depth so a cached subtree still enforces the same
    // bounded reader as an uncached subtree.
    static final class ReadDepth {int max;}
    static void enter(int nesting,ReadDepth depth){
        if(nesting>48)throw new IllegalArgumentException("placed feature nesting exceeded");
        if(depth!=null)depth.max=Math.max(depth.max,nesting);
    }
    @FunctionalInterface interface Reader {
        PlacedBlockFeature.Builder read(Object value,int nesting,ReadDepth depth);
    }
    record Configured(int id,PlacedBlockFeature.Builder plan) implements PlacedBlockFeature.Builder {
        public boolean place(FeatureRegion w,WorldgenRandom r,FeatureRegion.Pos p){return plan.place(w,r,p);}
    }

    StockFeatureCatalog(FeatureFacts facts,CarverProviders.Bounds bounds){this(facts,bounds,(StockStructureTemplates)null);}
    StockFeatureCatalog(FeatureFacts facts,CarverProviders.Bounds bounds,StockStructureTemplates templates){
        this(facts,bounds,()->templates,true,templates,new FeaturePredicates(facts,bounds),null);
    }
    static StockFeatureCatalog lazy(FeatureFacts facts,CarverProviders.Bounds bounds,Supplier<StockStructureTemplates> templates){
        return new StockFeatureCatalog(facts,bounds,templates,false,null,new FeaturePredicates(facts,bounds),null);
    }
    private StockFeatureCatalog(FeatureFacts facts,CarverProviders.Bounds bounds,Supplier<StockStructureTemplates> templates,
                                boolean concrete,StockStructureTemplates concreteTemplates,FeaturePredicates predicates,
                                FeatureProviders providers){
        this.facts=Objects.requireNonNull(facts);this.bounds=Objects.requireNonNull(bounds);
        this.templates=Objects.requireNonNull(templates);this.concrete=concrete;this.concreteTemplates=concreteTemplates;
        this.predicates=predicates;this.providers=providers==null?new FeatureProviders(facts,predicates,true):providers;
    }
    boolean matches(FeatureFacts facts,CarverProviders.Bounds bounds){return this.facts==facts&&this.bounds.equals(bounds);}
    /** A concrete structure-template owner may share the plans only where its
     * source is the same one. Never invoke a lazy template supplier just to
     * determine identity; differing sources still share only the providers. */
    synchronized StockFeatureCatalog forTemplates(StockStructureTemplates source){
        if(concrete&&source==concreteTemplates)return this;
        return otherTemplates.computeIfAbsent(source,key->new StockFeatureCatalog(facts,bounds,()->key,true,key,predicates,providers));
    }
    FeatureFacts facts(){return facts;}
    CarverProviders.Bounds bounds(){return bounds;}
    FeaturePredicates predicates(){return predicates;}
    FeatureProviders providers(){return providers;}
    Supplier<StockStructureTemplates> templates(){return templates;}

    synchronized PlacedBlockFeature readPlaced(Object raw,int nesting,ReadDepth parent){
        enter(nesting,parent);
        String name=raw instanceof String id?ClimateRouter.qualified(id):null;
        if(name!=null){
            var known=placedIds.get(name);
            if(known!=null){enter(nesting+known.depth(),parent);return known.placed();}
        }
        var relative=new ReadDepth();relative.max=nesting;
        var placed=new PlacedBlockFeature(name==null?raw:name,facts,bounds,templates,nesting,null,this,relative);
        enter(relative.max,parent);
        if(name!=null)placedIds.put(name,new NamedPlaced(placed,relative.max-nesting));
        return placed;
    }
    synchronized Configured readFeature(Object raw,int nesting,ReadDepth parent,Reader read){
        enter(nesting,parent);
        String name=raw instanceof String id?ClimateRouter.qualified(id):null;
        if(name!=null){
            var known=featureIds.get(name);
            if(known!=null){enter(nesting+known.depth(),parent);return known.feature();}
        }
        var relative=new ReadDepth();relative.max=nesting;
        var plan=read.read(name==null?raw:name,nesting,relative);
        var feature=new Configured(featureCount++,plan);
        enter(relative.max,parent);
        if(name!=null)featureIds.put(name,new NamedFeature(feature,relative.max-nesting));
        return feature;
    }
    synchronized int appendPlaced(){return placedCount++;}
    synchronized int placedCount(){return placedCount;}
    synchronized int featureCount(){return featureCount;}
    synchronized int namedPlacedCount(){return placedIds.size();}
    synchronized int namedFeatureCount(){return featureIds.size();}
}
