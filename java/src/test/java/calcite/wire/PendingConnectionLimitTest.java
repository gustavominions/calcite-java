package calcite.wire;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;

public final class PendingConnectionLimitTest {
    public static void main(String[] args)throws Exception {
        var logs=new ArrayList<String>();
        var p=new PendingConnectionLimit(1,false,logs::add);
        for(String name:new String[]{"127.0.0.1","127.9.9.9","10.0.0.1","10.255.255.255","172.16.0.1",
                "172.31.255.255","192.168.0.1","169.254.1.1","100.64.0.1","100.127.255.255",
                "::1","fc00::1","fdff::1","fe80::1","febf::1"}){
            var ip=InetAddress.getByName(name);
            check(p.key(ip)==PendingConnectionLimit.EXEMPT,name);
            if(ip.getAddress().length==4)check(p.key(mapped(ip))==PendingConnectionLimit.EXEMPT,name+" mapped");
        }
        for(String name:new String[]{"126.255.255.255","128.0.0.1","9.255.255.255","11.0.0.1","172.15.255.255",
                "172.32.0.1","192.167.255.255","192.169.0.1","169.253.1.1","169.255.1.1",
                "100.63.255.255","100.128.0.1","::2","::ffff:203.0.113.7","2001:db8::1","fbff::1","fe00::1","fec0::1"})
            check(p.key(InetAddress.getByName(name))!=PendingConnectionLimit.EXEMPT,name);
        var a=InetAddress.getByName("203.0.113.7");
        var b=InetAddress.getByName("198.51.100.4");
        var v6=InetAddress.getByName("2001:db8:1:2::3");
        check(p.key(v6)==p.key(InetAddress.getByName("2001:db8:1:ffff::4")),"same /48");
        check(p.key(v6)!=p.key(InetAddress.getByName("2001:db8:2::1")),"different /48");
        check(p.key(a)==p.key(mapped(a)),"mapped IPv4");
        check(p.acquire(p.key(a),a,5)&&p.acquire(p.key(b),b,6),"independent addresses");
        check(!p.acquire(p.key(mapped(a)),mapped(a),10),"mapped allowance");
        check(!p.acquire(p.key(a),a,60_000_000_009L)&&logs.size()==1,"quiet for one minute");
        check(!p.acquire(p.key(a),a,60_000_000_010L)&&logs.size()==2,"window expired");
        check(logs.stream().allMatch(m->m.contains("IP hidden")&&!m.contains(a.getHostAddress())),"log redaction");
        p.release(p.key(a));
        check(p.acquire(p.key(a),a,60_000_000_011L),"slot released");
        var off=new PendingConnectionLimit(0,true,m->{throw new AssertionError(m);});
        check(off.key(a)==PendingConnectionLimit.EXEMPT && off.acquire(off.key(a),a,5),"disabled");
        off.release(off.key(a));
        var named=new ArrayList<String>();
        var visible=new PendingConnectionLimit(1,true,named::add);
        var one=InetAddress.getByName("2001:db8:0:0:7:0:0:2");
        check(visible.acquire(visible.key(one),one,1)&&!visible.acquire(visible.key(one),one,2),"full IPv6 key");
        check(named.getFirst().contains("2001:db8::7:0:0:2:"),"first longest zero run");
        System.out.println("Prejoin policy: address classes, mapped IPv4, IPv6 /48, accounting, disabled limit and quiet logs");
    }

    private static InetAddress mapped(InetAddress ip)throws Exception {
        byte[] bytes=new byte[16];
        bytes[10]=bytes[11]=-1;
        System.arraycopy(ip.getAddress(),0,bytes,12,4);
        return Inet6Address.getByAddress(null,bytes,-1);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
