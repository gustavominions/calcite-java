package calcite.world;

import calcite.world.FeatureRegion.Pos;

final class PlantNeighborTopology {
    private static final int DOWN=0,UP=1,WATER=1;
    private static final Growing KELP=new Growing("minecraft:kelp",UP,true);
    private static final Growing TWISTING=new Growing("minecraft:twisting_vines",UP,false);
    private static final Growing WEEPING=new Growing("minecraft:weeping_vines",DOWN,false);
    private static final Growing CAVE=new Growing("minecraft:cave_vines",DOWN,false);

    private record Growing(String head,int direction,boolean water) {
        String body() { return head+"_plant"; }
        boolean has(int state) {
            String name=FeatureFacts.block(state);
            return name.equals(head)||name.equals(body());
        }
    }

    private PlantNeighborTopology() {}

    static int update(String shape,FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction,int neighbor) {
        var facts=world.facts();
        return switch(shape) {
            case "CactusBlock" -> {
                if(!predicates.survives(world,pos,state))blockTick(world,pos,state);
                yield state;
            }
            case "FrogspawnBlock" -> predicates.survives(world,pos,state)?state:FeatureRegion.AIR;
            case "SeaPickleBlock" -> {
                if(!predicates.survives(world,pos,state))yield FeatureRegion.AIR;
                if(value(state,"waterlogged","true"))waterTick(world,pos);
                yield state;
            }
            case "BubbleColumnBlock" -> {
                waterTick(world,pos);
                boolean into=direction==UP&&!same(state,neighbor)
                        &&facts.shape(neighbor).equals("LiquidBlock")&&facts.fluid(neighbor)==WATER
                        &&facts.fluidSource(neighbor)&&facts.fluidAmount(neighbor)>=8;
                if(direction==DOWN||into||!predicates.survives(world,pos,state))blockTick(world,pos,state);
                yield state;
            }
            case "ChorusFlowerBlock" -> {
                if(direction!=UP&&!predicates.survives(world,pos,state))blockTick(world,pos,state);
                yield state;
            }
            case "ChorusPlantBlock" -> {
                if(!predicates.survives(world,pos,state)) {
                    blockTick(world,pos,state);
                    yield state;
                }
                boolean connected=same(state,neighbor)||FeatureFacts.block(neighbor).equals("minecraft:chorus_flower")
                        ||direction==DOWN&&predicates.member(neighbor,"minecraft:supports_chorus_plant");
                yield FeatureFacts.property(state,FeaturePredicates.direction(direction),Boolean.toString(connected));
            }
            case "GrowingPlantHeadBlock" -> growingHead(predicates,world,pos,state,direction,neighbor);
            case "GrowingPlantBodyBlock" -> growingBody(predicates,world,pos,state,direction,neighbor);
            case "AttachedStemBlock" -> {
                boolean melon=FeatureFacts.block(state).equals("minecraft:attached_melon_stem");
                if(value(state,"facing",FeaturePredicates.direction(direction))
                        &&!FeatureFacts.block(neighbor).equals(melon?"minecraft:melon":"minecraft:pumpkin"))
                    yield FeatureFacts.property(SurfaceAssets.state(melon?"minecraft:melon_stem":"minecraft:pumpkin_stem"),"age","7");
                yield predicates.survives(world,pos,state)?state:FeatureRegion.AIR;
            }
            case "FarmlandBlock" -> {
                if(direction==UP&&!predicates.survives(world,pos,state))blockTick(world,pos,state);
                yield state;
            }
            case "CreakingHeartBlock" -> {
                blockTick(world,pos,state);
                yield state;
            }
            default -> throw new IllegalArgumentException("not a plant neighbor shape: "+shape);
        };
    }

    private static int growingHead(FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction,int neighbor) {
        var plant=growing(state);
        int grow=plant.direction();
        boolean makeBody=direction==grow&&plant.has(neighbor);
        if(direction==(grow^1)) {
            if(!predicates.survives(world,pos,state))blockTick(world,pos,state);
            else makeBody=plant.has(world.state(pos.move(0,grow==UP?1:-1,0)));
        }
        if(!makeBody) {
            if(plant.water())waterTick(world,pos);
            return state;
        }
        return copyBerries(plant,state,SurfaceAssets.state(plant.body()));
    }

    private static int growingBody(FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction,int neighbor) {
        var plant=growing(state);
        int grow=plant.direction();
        if(direction==(grow^1)&&!predicates.survives(world,pos,state))blockTick(world,pos,state);
        if(direction==grow&&!plant.has(neighbor)) {
            int age=world.regionRandom().nextInt(25);
            int newHead=FeatureFacts.property(SurfaceAssets.state(plant.head()),"age",Integer.toString(age));
            return copyBerries(plant,state,newHead);
        }
        if(plant.water())waterTick(world,pos);
        return state;
    }

    private static int copyBerries(Growing plant,int from,int to) {
        return plant==CAVE?FeatureFacts.property(to,"berries",Boolean.toString(value(from,"berries","true"))):to;
    }

    private static Growing growing(int state) {
        return switch(FeatureFacts.block(state)) {
            case "minecraft:kelp","minecraft:kelp_plant" -> KELP;
            case "minecraft:twisting_vines","minecraft:twisting_vines_plant" -> TWISTING;
            case "minecraft:weeping_vines","minecraft:weeping_vines_plant" -> WEEPING;
            case "minecraft:cave_vines","minecraft:cave_vines_plant" -> CAVE;
            default -> throw new UnsupportedOperationException("unknown growing plant: "+FeatureFacts.block(state));
        };
    }

    private static void waterTick(FeatureRegion world,Pos pos) { world.schedule(true,WATER,pos,0); }
    private static void blockTick(FeatureRegion world,Pos pos,int state) { world.schedule(false,FeatureFacts.blockId(state),pos,0); }
    private static boolean same(int left,int right) { return FeatureFacts.blockId(left)==FeatureFacts.blockId(right); }
    private static boolean value(int state,String key,String value) { return FeatureFacts.property(state,key,value)==state; }
}
