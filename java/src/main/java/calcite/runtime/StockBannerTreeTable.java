package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import java.util.*;
import java.util.function.Function;

/**
 * Mutable transaction-local port of pinned Calx d41d6e11
 * runtime/calx_jtable.c (rotate, fixup, treeify, tree put/remove, split).
 * Keys here are canonical ASCII banner/frame positions, with a total string
 * ordering; no identity-hash tie can occur. The frozen receipt stores
 * root, parent/children, colors and the actual bin chain by key. Restoring
 * it never re-inserts or re-balances an existing tree.
 */
final class StockBannerTreeTable {
    private static final int TREE_AT=8,TREE_BINS=64,LIST_AT=6;
    private static final class Node {
        final String key;final int hash;
        CompoundTag row;
        Node next,prev,parent,left,right;
        boolean red;
        Node(String key,CompoundTag row){
            this.key=key;this.row=row;int h=key.hashCode();hash=h^(h>>>16);
        }
    }
    private static final class Bin { Node head;boolean tree; }
    private Bin[] bins;
    private final Map<String,Node> byKey=new HashMap<>();
    private final Function<CompoundTag,String> rowKey;
    private final int limit;
    StockBannerTreeTable(){this(StockBannerIndex::key,StockSavedMapDecorations.MAX_LITERAL_BANNERS);}
    private StockBannerTreeTable(Function<CompoundTag,String> rowKey,int limit){
        bins=new Bin[0];this.rowKey=rowKey;this.limit=limit;
    }
    static StockBannerTreeTable frames(){return new StockBannerTreeTable(StockFrameIndex::key,StockSavedMapDecorations.MAX_ROWS);}
    private static Bin[] bins(int n){
        var out=new Bin[n];for(int i=0;i<n;i++)out[i]=new Bin();return out;
    }

    /** Restore exact bin order and live tree links, not a fresh map. */
    StockBannerTreeTable(StockBannerIndex source){
        this();restore(source.capacity(),source.rows(),source.trees());
    }
    StockBannerTreeTable(StockFrameIndex source){
        this(StockFrameIndex::key,StockSavedMapDecorations.MAX_ROWS);
        restore(source.capacity(),source.rows(),source.trees());
    }
    private void restore(int capacity,List<CompoundTag> rows,List<StockBannerIndex.TreeBin> trees){
        bins=bins(capacity);
        var tails=new Node[bins.length];
        for(var row:rows){
            String key=rowKey.apply(row);
            var n=new Node(key,row);int b=n.hash&(bins.length-1);
            if(byKey.put(key,n)!=null)throw new IllegalArgumentException("duplicate marker receipt");
            if(tails[b]==null)bins[b].head=n;else{tails[b].next=n;n.prev=tails[b];}
            tails[b]=n;
        }
        for(var tree:trees){
            int b=tree.bucket();
            if(b<0||b>=bins.length||bins[b].tree||bins[b].head==null)throw new IllegalArgumentException("tree bin receipt");
            bins[b].tree=true;
            var seen=new HashSet<String>();
            int count=0;for(var n=bins[b].head;n!=null;n=n.next)count++;
            for(var link:tree.nodes()){
                var n=byKey.get(link.key());
                if(n==null||(n.hash&(bins.length-1))!=b||!seen.add(n.key))
                    throw new IllegalArgumentException("tree link receipt");
                n.parent=link(link.parent(),b);n.left=link(link.left(),b);n.right=link(link.right(),b);n.red=link.red();
            }
            if(seen.size()!=count||bins[b].head.parent!=null||
                    !validTree(bins[b].head,count))throw new IllegalArgumentException("tree shape receipt");
        }
    }
    private Node link(String key,int b){
        if(key==null)return null;
        var n=byKey.get(key);
        if(n==null||(n.hash&(bins.length-1))!=b)throw new IllegalArgumentException("foreign tree link");
        return n;
    }
    private static boolean validTree(Node root,int count){
        var seen=new HashSet<Node>();
        return !root.red&&blackHeight(root,null,null,null,seen)>0&&seen.size()==count;
    }
    private static int blackHeight(Node n,Node parent,Node lo,Node hi,Set<Node> seen){
        if(n==null)return 1;
        if(!seen.add(n)||n.parent!=parent||lo!=null&&direction(n,lo)<=0||hi!=null&&direction(n,hi)>=0||
                n.red&&(red(n.left)||red(n.right)))return -1;
        int l=blackHeight(n.left,n,lo,n,seen),r=blackHeight(n.right,n,n,hi,seen);
        return l<=0||l!=r?-1:l+(n.red?0:1);
    }
    private record Cut(int capacity,List<CompoundTag> rows,List<StockBannerIndex.TreeBin> trees){}
    StockBannerIndex freeze(){
        var cut=freezeTable();return new StockBannerIndex(cut.capacity,cut.rows,cut.trees);
    }
    StockFrameIndex freezeFrames(){
        var cut=freezeTable();return new StockFrameIndex(cut.capacity,cut.rows,cut.trees);
    }
    private Cut freezeTable(){
        var rows=new ArrayList<CompoundTag>();var trees=new ArrayList<StockBannerIndex.TreeBin>();
        for(int b=0;b<bins.length;b++){
            var bin=bins[b];var links=new ArrayList<StockBannerIndex.TreeNode>();
            for(var n=bin.head;n!=null;n=n.next){
                rows.add(n.row);
                if(bin.tree)links.add(new StockBannerIndex.TreeNode(n.key,key(n.parent),key(n.left),key(n.right),n.red));
            }
            if(bin.tree){
                if(bin.head.parent!=null||!validTree(bin.head,links.size()))
                    throw new IllegalStateException("invalid native marker tree");
                trees.add(new StockBannerIndex.TreeBin(b,List.copyOf(links)));
            }
        }
        if(rows.size()!=byKey.size())throw new IllegalStateException("marker table membership");
        return new Cut(bins.length,rows,trees);
    }
    private static String key(Node n){return n==null?null:n.key;}
    boolean put(CompoundTag row){
        String key=rowKey.apply(row);if(key==null)return false;
        var old=byKey.get(key);
        if(old!=null){old.row=row;return true;}
        if(byKey.size()>=limit)return false;
        if(bins.length==0)resize();
        var n=new Node(key,row);
        var bin=bins[n.hash&(bins.length-1)];
        byKey.put(key,n);
        if(bin.head==null)bin.head=n;
        else if(bin.tree)treePut(bin,n);
        else{
            var tail=bin.head;int depth=1;
            while(tail.next!=null){tail=tail.next;depth++;}
            tail.next=n;n.prev=tail;
            if(depth>=TREE_AT){
                if(bins.length<TREE_BINS)resize();else treeify(bin);
            }
        }
        // Native collision growth precedes the len/threshold check.
        if(byKey.size()>bins.length*3/4)resize();
        return true;
    }
    boolean remove(String key){
        var z=byKey.remove(key);if(z==null)return false;
        var bin=bins[z.hash&(bins.length-1)];
        if(bin.tree)treeRemove(bin,z);
        else{
            var before=z.prev;var after=z.next;
            if(before==null)bin.head=after;else before.next=after;
            if(after!=null)after.prev=before;
        }
        return true;
    }

    private static boolean red(Node n){return n!=null&&n.red;}
    private static Node rotateLeft(Node root,Node x){
        var y=x.right;x.right=y.left;
        if(y.left!=null)y.left.parent=x;
        y.parent=x.parent;
        if(x.parent==null)root=y;
        else if(x==x.parent.left)x.parent.left=y;
        else x.parent.right=y;
        y.left=x;x.parent=y;return root;
    }
    private static Node rotateRight(Node root,Node x){
        var y=x.left;x.left=y.right;
        if(y.right!=null)y.right.parent=x;
        y.parent=x.parent;
        if(x.parent==null)root=y;
        else if(x==x.parent.right)x.parent.right=y;
        else x.parent.left=y;
        y.right=x;x.parent=y;return root;
    }
    private static Node insertFixup(Node root,Node x){
        x.red=true;
        while(red(x.parent)){
            var xp=x.parent;var xpp=xp.parent;
            if(xp==xpp.left){
                var uncle=xpp.right;
                if(red(uncle)){
                    xp.red=false;uncle.red=false;xpp.red=true;x=xpp;continue;
                }
                if(x==xp.right){x=xp;root=rotateLeft(root,x);xp=x.parent;xpp=xp.parent;}
                xp.red=false;xpp.red=true;root=rotateRight(root,xpp);
            }else{
                var uncle=xpp.left;
                if(red(uncle)){
                    xp.red=false;uncle.red=false;xpp.red=true;x=xpp;continue;
                }
                if(x==xp.left){x=xp;root=rotateRight(root,x);xp=x.parent;xpp=xp.parent;}
                xp.red=false;xpp.red=true;root=rotateLeft(root,xpp);
            }
        }
        root.red=false;return root;
    }
    private static Node deleteFixup(Node root,Node x){
        while(x!=root&&!x.red){
            var xp=x.parent;
            if(x==xp.left){
                var w=xp.right;
                if(w.red){w.red=false;xp.red=true;root=rotateLeft(root,xp);w=xp.right;}
                if(!red(w.left)&&!red(w.right)){w.red=true;x=xp;continue;}
                if(!red(w.right)){w.left.red=false;w.red=true;root=rotateRight(root,w);w=xp.right;}
                w.red=xp.red;xp.red=false;w.right.red=false;root=rotateLeft(root,xp);
            }else{
                var w=xp.left;
                if(w.red){w.red=false;xp.red=true;root=rotateRight(root,xp);w=xp.left;}
                if(!red(w.left)&&!red(w.right)){w.red=true;x=xp;continue;}
                if(!red(w.left)){w.right.red=false;w.red=true;root=rotateLeft(root,w);w=xp.left;}
                w.red=xp.red;xp.red=false;w.left.red=false;root=rotateRight(root,xp);
            }
            x=root;
        }
        x.red=false;return root;
    }
    private static void rootToFront(Bin bin,Node root){
        var first=bin.head;
        if(root!=first){
            var before=root.prev;var after=root.next;
            if(after!=null)after.prev=before;
            if(before!=null)before.next=after;
            first.prev=root;root.next=first;root.prev=null;
        }
        bin.head=root;bin.tree=true;
    }
    private static int direction(Node x,Node p){
        if(p.hash>x.hash)return -1;
        if(p.hash<x.hash)return 1;
        return x.key.compareTo(p.key)>0?1:-1;
    }
    private static Node treeLink(Node root,Node x){
        Node p=root,parent;int dir;
        do{
            parent=p;dir=direction(x,p);p=dir<0?p.left:p.right;
        }while(p!=null);
        x.parent=parent;x.left=x.right=null;
        if(dir<0)parent.left=x;else parent.right=x;
        return parent;
    }
    private static void treeify(Bin bin){
        Node root=null,prev=null;
        for(var x=bin.head;x!=null;prev=x,x=x.next){
            x.prev=prev;
            if(root==null){x.parent=x.left=x.right=null;x.red=false;root=x;continue;}
            treeLink(root,x);root=insertFixup(root,x);
        }
        rootToFront(bin,root);
    }
    private static void treePut(Bin bin,Node x){
        var root=bin.head;var parent=treeLink(root,x);var after=parent.next;
        x.next=after;parent.next=x;x.prev=parent;
        if(after!=null)after.prev=x;
        rootToFront(bin,insertFixup(root,x));
    }
    private static void treeRemove(Bin bin,Node z){
        var root=bin.head;var before=z.prev;var after=z.next;var first=root;
        if(before==null){first=after;bin.head=after;}else before.next=after;
        if(after!=null)after.prev=before;
        if(first==null){bin.tree=false;return;}
        // Native small-tree predicate is structural, not size alone.
        if(root.right==null||root.left==null||root.left.left==null){
            bin.head=first;bin.tree=false;return;
        }
        if(z.left!=null&&z.right!=null){
            var s=z.right;while(s.left!=null)s=s.left;
            boolean c=s.red;s.red=z.red;z.red=c;
            var zp=z.parent;var zl=z.left;var zr=z.right;var sr=s.right;
            if(s==zr){s.right=z;z.parent=s;}
            else{
                var sp=s.parent;
                if(s==sp.left)sp.left=z;else sp.right=z;
                z.parent=sp;s.right=zr;zr.parent=s;
            }
            z.left=null;z.right=sr;
            if(sr!=null)sr.parent=z;
            s.left=zl;zl.parent=s;s.parent=zp;
            if(zp==null)root=s;else if(z==zp.left)zp.left=s;else zp.right=s;
        }
        var child=z.left!=null?z.left:z.right;
        if(child!=null){
            var zp=z.parent;child.parent=zp;
            if(zp==null)root=child;else if(z==zp.left)zp.left=child;else zp.right=child;
            if(!z.red)root=deleteFixup(root,child);
        }else{
            if(!z.red)root=deleteFixup(root,z);
            var zp=z.parent;
            if(zp!=null){if(z==zp.left)zp.left=null;else zp.right=null;}
        }
        rootToFront(bin,root);
    }
    private void resize(){
        int old=bins.length;
        var next=bins(old==0?16:old*2);
        for(int j=0;j<old;j++){
            var from=bins[j];if(from.head==null)continue;
            var lo=next[j];var hi=next[j+old];Node loEnd=null,hiEnd=null;
            int loCount=0,hiCount=0;
            for(Node x=from.head,n;x!=null;x=n){
                n=x.next;x.next=null;
                if((x.hash&old)!=0){
                    x.prev=hiEnd;
                    if(hiEnd==null)hi.head=x;else hiEnd.next=x;
                    hiEnd=x;hiCount++;
                }else{
                    x.prev=loEnd;
                    if(loEnd==null)lo.head=x;else loEnd.next=x;
                    loEnd=x;loCount++;
                }
            }
            if(!from.tree)continue;
            if(lo.head!=null&&loCount>LIST_AT){
                if(hi.head==null)lo.tree=true;else treeify(lo);
            }
            if(hi.head!=null&&hiCount>LIST_AT){
                if(lo.head==null)hi.tree=true;else treeify(hi);
            }
        }
        bins=next;
    }
}
