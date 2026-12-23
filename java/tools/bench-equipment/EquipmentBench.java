package calcite.runtime;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.lang.management.ManagementFactory;
public class EquipmentBench{
 static volatile double sink;
 public static void main(String[] args){
  var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
  long thread=Thread.currentThread().threadId();
  Map<Equipment,Stack> diamond=load("diamond"), iron=load("iron"), no=Map.of(), gold=load("golden");
  List<Map<Equipment,Stack>> sets=List.of(diamond,iron,no,gold);
  var attrs=new String[]{"minecraft:armor","minecraft:armor_toughness","minecraft:attack_damage","minecraft:attack_speed","minecraft:movement_speed"};
  double[] cpu=new double[9],alloc=new double[9];
  for(int round=-4;round<9;round++){
   long c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);double n=0;
   for(int i=0;i<50000;i++){
    var gear=sets.get(i&3);
    for(String attr:attrs)n+=StockEquipmentSlots.attribute(gear,attr,0);
   }
   sink=n;
   if(round>=0){cpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;alloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/250000.0;}
  }
  Arrays.sort(cpu);Arrays.sort(alloc);System.out.printf(Locale.ROOT,"cpu_ms %.3f alloc_B_per_lookup %.3f checksum %.4f%n",cpu[4],alloc[4],sink);
 }
 static Map<Equipment,Stack> load(String metal){
  var out=new EnumMap<Equipment,Stack>(Equipment.class);
  for(var e:Map.of(Equipment.HEAD,"helmet",Equipment.CHEST,"chestplate",Equipment.LEGS,"leggings",Equipment.FEET,"boots",Equipment.MAINHAND,"sword").entrySet())
    out.put(e.getKey(),new Stack(StockItemData.id("minecraft:"+metal+"_"+e.getValue()),1,List.of()));
  return Map.copyOf(out);
 }
}
