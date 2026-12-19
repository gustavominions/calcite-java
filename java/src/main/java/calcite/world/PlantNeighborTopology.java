package calcite.world;

import calcite.world.FeatureRegion.Pos;

final class PlantNeighborTopology {
    private static final int DOWN=0,UP=1,WATER=1;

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
        String head=FeatureFacts.block(state);
        String body=switch(head) {
            case "minecraft:kelp","minecraft:twisting_vines","minecraft:weeping_vines","minecraft:cave_vines" -> head+"_plant";
            default -> throw new UnsupportedOperationException("unknown growing plant head: "+head);
        };
        boolean kelp=head.equals("minecraft:kelp");
        int grow=kelp||head.equals("minecraft:twisting_vines")?UP:DOWN;
        boolean makeBody=direction==grow&&isPart(neighbor,state,body);
        if(direction==(grow^1)) {
            if(!predicates.survives(world,pos,state))blockTick(world,pos,state);
            else makeBody=isPart(world.state(pos.move(0,grow==UP?1:-1,0)),state,body);
        }
        if(!makeBody) {
            if(kelp)waterTick(world,pos);
            return state;
        }
        int converted=SurfaceAssets.state(body);
        if(head.equals("minecraft:cave_vines"))
            converted=FeatureFacts.property(converted,"berries",Boolean.toString(value(state,"berries","true")));
        return converted;
    }

    private static void waterTick(FeatureRegion world,Pos pos) { world.schedule(true,WATER,pos,0); }
    private static void blockTick(FeatureRegion world,Pos pos,int state) { world.schedule(false,FeatureFacts.blockId(state),pos,0); }
    private static boolean same(int left,int right) { return FeatureFacts.blockId(left)==FeatureFacts.blockId(right); }
    private static boolean isPart(int candidate,int head,String body) { return same(candidate,head)||FeatureFacts.block(candidate).equals(body); }
    private static boolean value(int state,String key,String value) { return FeatureFacts.property(state,key,value)==state; }
}
