package calcite.plugin;

import calcite.wire.PlayParticlePackets;
import java.nio.*;
import java.util.*;

public final class CalciteV1PlayerParticlesTest {
    private static final long PLAYER=CalciteV1.Handle.make(1,1,1).raw(), WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static final UUID UUID_1=new UUID(1,1);
    private static CalciteV1HostServices.Argument scalar(String type,long bits){
        return new CalciteV1HostServices.Argument(type,bits,new byte[0]);
    }
    private static CalciteV1HostServices.Argument vec(double x,double y,double z){
        return new CalciteV1HostServices.Argument("layout:Vec3",0,ByteBuffer.allocate(24)
                .order(ByteOrder.LITTLE_ENDIAN).putDouble(x).putDouble(y).putDouble(z).array());
    }
    private static int show(CalciteV1HostServices.Loan loan,long entry,CalciteV1HostServices.Argument at,CalciteV1HostServices.Argument spread){
        return show(loan,167,entry,at,spread);
    }
    private static int show(CalciteV1HostServices.Loan loan,int id,long entry,CalciteV1HostServices.Argument at,CalciteV1HostServices.Argument spread){
        return loan.invoke(id,List.of(id==57?scalar("handle:world",WORLD):scalar("handle:player",PLAYER),scalar("handle:registry_entry",entry),
                at,spread,scalar("i32",7),scalar("f32",Float.floatToRawIntBits(0.5f)))).status();
    }
    private static void eq(int wanted,int got){if(wanted!=got)throw new AssertionError(wanted+" != "+got);}
    public static void main(String[] args)throws Exception {
        var sent=new ArrayList<byte[]>();
        var worldPackets=new ArrayList<byte[]>();
        var sink=new calcite.runtime.PreparedCohortService.PluginWorldMessages(){
            public boolean send(UUID id,byte[] body){if(!id.equals(UUID_1))throw new AssertionError(id);sent.add(body);return true;}
            public void particles(String dim,double x,double y,double z,byte[] body){
                if(!dim.equals("minecraft:overworld"))throw new AssertionError(dim);worldPackets.add(body);
            }
        };
        var svc=new CalciteV1PlayerMessages(()->sink);
        var worlds=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,WORLD,"minecraft:overworld")),Map.of(),null);
        var p=new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER,"p",UUID_1),WORLD,0,0,0,
                0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0);
        var region=new CalciteV1AdmissionView(CalciteV1AdmissionView.Region.forOwner(0,WORLD),null);
        var players=new CalciteV1PlayerView(List.of(p),List.of(),null,List.of(),null,null);
        var inv=new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,0),0,1);
        int simple=0;
        var at=vec(-30_000_000,-20_000_000,-30_000_000);var spread=vec(-0.25,3.0,0);
        long flame=CalciteV1.Handle.make(6,PlayParticlePackets.Type.FLAME.ordinal(),9).raw();
        try(var loan=svc.begin("particle",inv,worlds,players,region)){
            for(var type:PlayParticlePackets.Type.values()){
                long entry=CalciteV1.Handle.make(6,type.ordinal(),9).raw();
                int status=show(loan,entry,at,spread);
                eq(status,show(loan,57,entry,at,spread));
                if(type.layout()==PlayParticlePackets.Layout.SIMPLE){eq(0,status);simple++;}
                else eq(CalciteV1.UNSUPPORTED,status);
            }
            eq(-2,show(loan,CalciteV1.Handle.make(6,0,8).raw(),at,spread));
            eq(-2,show(loan,CalciteV1.Handle.make(6,0xffff_ffffL,9).raw(),at,spread));
            eq(-1,show(loan,flame,vec(30_000_000,0,0),spread));
            eq(-1,show(loan,flame,vec(0,20_000_000,0),spread));
            eq(-1,show(loan,flame,vec(0,0,Double.NaN),spread));
            eq(-1,show(loan,flame,at,vec(Double.MAX_VALUE,0,0)));
            eq(0,sent.size());eq(0,worldPackets.size());loan.finish(true);
        }
        eq(24,PlayParticlePackets.Type.values().length-simple);eq(simple,sent.size());eq(simple,worldPackets.size());
        int i=0;for(var type:PlayParticlePackets.Type.values())if(type.layout()==PlayParticlePackets.Layout.SIMPLE){
            if(!Arrays.equals(sent.get(i),worldPackets.get(i)))throw new AssertionError(type);
            var packet=PlayParticlePackets.decode(sent.get(i++));if(packet.particle().type()!=type)throw new AssertionError(type);
        }
        System.out.println("player/world particles: "+simple+" stock simple types queued, 24 option-bearing types refused");
    }
}
