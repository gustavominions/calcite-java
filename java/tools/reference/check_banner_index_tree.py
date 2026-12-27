#!/usr/bin/env python3
"""Pinned Calx JavaHashMap exact banner/frame RB-tree receipt witness.

Compile the native runtime C unmodified. Generated list/tree put/take and
spare-node behavior are driven here with the same canonical ASCII keys.
Compare both packed bin chain order and every live red-black node's
parent/left/right/color (by key rather than transient allocation ID).
"""
import hashlib
import pathlib
import subprocess
import sys
import tempfile
from check_frame_index_resize import ABI, REVISION, DIGEST

HARNESS = r"""
#include "calx_rt.h"
#include <assert.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
typedef struct {cx_i32 hash,next; char key[64];} Node;
void cx_jt_treeify_bin(cx_jtable*,cx_usize,cx_jt_order,cx_i32);
void cx_jt_tree_put(cx_jtable*,cx_usize,cx_jt_order,cx_u32,cx_i32);
void cx_jt_tree_remove(cx_jtable*,cx_usize,cx_u32,cx_i32);
void* cx_alloc(cx_usize n){return malloc(n);}
void* cx_realloc(void* p,cx_usize old,cx_usize n){(void)old;return realloc(p,n);}
void cx_free(void* p,cx_usize n){(void)n;free(p);}
static int order(const void* nodes,cx_i32 a,cx_i32 b){
    const Node* v=nodes;return strcmp(v[a].key,v[b].key);
}
static cx_u32 hash(const char* key){
    cx_u32 h=0;for(const char* k=key;*k;k++)h=h*31+(unsigned char)*k;
    return h^(h>>16);
}
static cx_i32 find(cx_jtable* m,const char* key){
    if(!m->cap)return -1;
    cx_u32 h=hash(key),b=h&(m->cap-1);
    for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=((Node*)m->nodes)[i].next){
        Node* nodes=m->nodes;
        if(nodes[i].hash==(cx_i32)h&&!strcmp(nodes[i].key,key))return i;
    }
    return -1;
}
static void put(cx_jtable* m,const char* key){
    if(!m->cap)cx_jt_resize(m,sizeof(Node),order);
    cx_u32 h=hash(key),b=h&(m->cap-1);cx_i32 head=m->heads[b],tail=-1;int depth=0;
    for(cx_i32 i=cx_jt_first(head);i>=0;i=((Node*)m->nodes)[i].next){
        Node* nodes=m->nodes;depth++;
        assert(strcmp(nodes[i].key,key)!=0);tail=i;
    }
    assert(m->len<257);
    cx_i32 i=cx_jt_new_node(m,sizeof(Node));
    Node* nodes=m->nodes;nodes[i]=(Node){(cx_i32)h,-1,""};strcpy(nodes[i].key,key);
    if(head<0)cx_jt_tree_put(m,sizeof(Node),order,b,i);
    else{
        if(tail<0)m->heads[b]=i+1;else nodes[tail].next=i;
        if(depth>=8)cx_jt_treeify_bin(m,sizeof(Node),order,(cx_i32)h);
    }
    if(++m->len>m->thr)cx_jt_resize(m,sizeof(Node),order);
}
static void remove_key(cx_jtable* m,const char* key){
    cx_u32 h=hash(key),b=h&(m->cap-1);cx_i32 tail=-1,found=-1;
    for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=((Node*)m->nodes)[i].next){
        Node* nodes=m->nodes;
        if(nodes[i].hash==(cx_i32)h&&!strcmp(nodes[i].key,key)){found=i;break;}
        tail=i;
    }
    assert(found>=0);Node* nodes=m->nodes;
    if(m->heads[b]<0)cx_jt_tree_remove(m,sizeof(Node),b,found);
    else if(tail<0)m->heads[b]=nodes[found].next+1;
    else nodes[tail].next=nodes[found].next;
    m->len--;nodes[found].next=(cx_i32)m->spare-1;m->spare=(cx_u32)found+1;
}
static void reload(cx_jtable* m){
    char keys[257][64];int n=0;Node* nodes=m->nodes;
    for(cx_u32 b=0;b<m->cap;b++)
        for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=nodes[i].next)strcpy(keys[n++],nodes[i].key);
    cx_jt_free(m,sizeof(Node));memset(m,0,sizeof(*m));
    for(int i=0;i<n;i++)put(m,keys[i]);
}
static const char* ref(Node* nodes,cx_i32 n){return n<0?"~":nodes[n].key+7;}
int main(void){
    char op,at[64],key[64];cx_jtable m={0},frames={0};
    int frame_mode=0,frame_tree_mode=0;
    for(int step=1;scanf(" %c %63s",&op,at)==2;step++){
        char checked[257][64];int nchecked=0;
        if(op=='R'){
            reload(&m);if(frame_mode)reload(&frames);
        }
        else if(op=='F'||op=='T'){
            // The world's MapData owns an independent frame table.
            // Its value replacement or insertion never touches the
            // retained native banner tree.
            int n=snprintf(key,sizeof key,"frame-%s",at);assert(n>0&&n<(int)sizeof(key));
            frame_mode=1;if(op=='T')frame_tree_mode=1;
            if(find(&frames,key)<0)put(&frames,key);
            assert(frames.len<=256);
        }
        else if(op=='C'){
            // Native check_banners first gathers every key of this
            // physical column in *current* JavaHashMap iteration order.
            int x,z;assert(sscanf(at,"%d,%d",&x,&z)==2);
            Node* nodes=m.nodes;
            for(cx_u32 b=0;b<m.cap;b++)
                for(cx_i32 i=cx_jt_first(m.heads[b]);i>=0;i=nodes[i].next){
                    int bx,by,bz;assert(sscanf(nodes[i].key+7,"%d,%d,%d",&bx,&by,&bz)==3);
                    if(bx==x&&bz==z)strcpy(checked[nchecked++],nodes[i].key);
                }
            // Only after the complete group has been observed do
            // removals occur; another column sees the updated tree.
            for(int i=0;i<nchecked;i++)remove_key(&m,checked[i]);
        }
        else{
            int n=snprintf(key,sizeof key,"banner-%s",at);assert(n>0&&n<(int)sizeof(key));
            if(op=='+')put(&m,key);
            else if(op=='=')assert(find(&m,key)>=0);
            else{assert(op=='-');remove_key(&m,key);}
        }
        assert(m.cap<=512);
        printf("step %d %c %s %u",step,op,at,m.cap);
        Node* nodes=m.nodes;
        for(cx_u32 b=0;b<m.cap;b++)
            for(cx_i32 i=cx_jt_first(m.heads[b]);i>=0;i=nodes[i].next)printf(" %s",nodes[i].key+7);
        for(cx_u32 b=0;b<m.cap;b++)if(m.heads[b]<0){
            printf(" |%u",b);
            cx_jtnode* t=m.tree;
            for(cx_i32 i=cx_jt_first(m.heads[b]);i>=0;i=nodes[i].next){
                printf(" %s:%s:%s:%s:%d",ref(nodes,i),ref(nodes,t[i].parent),ref(nodes,t[i].left),
                        ref(nodes,t[i].right),(int)t[i].red);
            }
        }
        if(op=='C'){
            printf(" @");for(int i=0;i<nchecked;i++)printf(" %s",checked[i]+7);
        }
        if(frame_mode){
            printf(" #F");if(frame_tree_mode)printf("@%u",frames.cap);
            Node* rows=frames.nodes;
            for(cx_u32 b=0;b<frames.cap;b++)
                for(cx_i32 i=cx_jt_first(frames.heads[b]);i>=0;i=rows[i].next)printf(" %s",rows[i].key+6);
            for(cx_u32 b=0;b<frames.cap;b++)if(frames.heads[b]<0){
                printf(" #FT%u",b);cx_jtnode* t=frames.tree;
                for(cx_i32 i=cx_jt_first(frames.heads[b]);i>=0;i=rows[i].next){
                    printf(" %s:%s:%s:%s:%d",rows[i].key+6,
                        t[i].parent<0?"~":rows[t[i].parent].key+6,
                        t[i].left<0?"~":rows[t[i].left].key+6,
                        t[i].right<0?"~":rows[t[i].right].key+6,(int)t[i].red);
                }
            }
        }
        puts("");
    }
    cx_jt_free(&m,sizeof(Node));cx_jt_free(&frames,sizeof(Node));
}
"""

def main():
    if len(sys.argv) != 3:
        raise SystemExit("usage: check_banner_index_tree.py CALX_CHECKOUT JAVA_TABLE")
    source = subprocess.check_output(
        ["git", "-C", sys.argv[1], "show", f"{REVISION}:runtime/calx_jtable.c"])
    assert hashlib.sha256(source).hexdigest() == DIGEST
    java = pathlib.Path(sys.argv[2]).read_bytes()
    lines = java.splitlines()
    operations = b"\n".join(b" ".join(line.split()[2:4]) for line in lines) + b"\n"
    with tempfile.TemporaryDirectory() as name:
        d = pathlib.Path(name)
        (d / "calx_rt.h").write_text(ABI)
        (d / "calx_jtable.c").write_bytes(source)
        (d / "witness.c").write_text(HARNESS)
        subprocess.run(["cc", "-std=c11", "-O2", str(d / "calx_jtable.c"),
                        str(d / "witness.c"), "-o", str(d / "witness")], check=True)
        native = subprocess.check_output([str(d / "witness")], input=operations)
    if native != java:
        for j,n in zip(java.splitlines(),native.splitlines()):
            if j!=n:
                print("java",j[:2000].decode());print("native",n[:2000].decode());break
        raise AssertionError("native banner tree receipt differs")
    print(f"native retained tree: {len(lines)} operations, {len(native)} bytes, sha256 {hashlib.sha256(native).hexdigest()}")

if __name__ == "__main__":
    main()
