#!/usr/bin/env python3
"""Regenerate the independently pinned native distance graph witness (no server startup)."""
import struct
import sys
from pathlib import Path
from parity_inventory import adapter, invoke, verify_native_receipt

def read_snapshot(payload,pos):
    def number(fmt, size):
        nonlocal pos
        n=struct.unpack_from(fmt,payload,pos)[0];pos+=size;return n
    def i(): return number(">i",4)
    def q(): return number(">q",8)
    def byte(): return number(">B",1)
    def skip(n):
        nonlocal pos
        pos+=n
    holders={}
    for j in range(i()):
        k=q();holders[k]=(i(),byte(),i())
    pending=i();skip(17*pending)
    dropping=i();skip(8*dropping)
    unloads=i();skip(1)
    releases=i();skip(8*releases)
    skip(1)
    executing=i();skip(8*executing)
    _=i()
    while i()>=0:
        count=i();skip(12*count)
    skip(4*4)
    tickets={}
    for j in range(i()):
        k=q();tickets[k]=[(byte(),i(),q()) for _ in range(i())]
    note_length=i();skip(note_length)
    sims={q():i() for _ in range(i())}
    return dict(holders=holders,sims=sims,tickets=tickets,dropping=dropping)

def key(x,z): return (z<<32)|(x&0xffffffff)

def drain():
    # Same original core graphs; default probe dispatcher cap is four rather than the
    # live Level.PLAYER_LOADS cap. Run enough checks for both to settle.
    return [['update'],['dispatch',10000],['main',10000],['ready_first',10000],['promote']]*75
phases=[
 ('one',[['view',2],['simulation',2],['player',301,-1,-1]]+drain()),
 ('two',[['player',302,-1,-1]]+drain()),
 ('cross',[['unplayer',301,-1,-1],['player',301,0,-1]]+drain()),
 ('quit',[['unplayer',301,0,-1]]+drain()),
 ('reaped',[['drop'],['unload',10000],['promote']]),
 ('last',[['unplayer',302,-1,-1]]+drain()+[['drop'],['unload',10000],['promote']])
]
A=key(-1,-1);B=key(0,-1)
def skip_output(ops,blob):
    off=0
    for op in ops:
        name=op[0]
        if name in ('update','promote'):off+=1
        elif name in ('dispatch','main','ready_first','unload'):off+=4
        elif name=='drop':off+=4+struct.unpack_from('>i',blob,off)[0]*8
    return off
ops=[]
if len(sys.argv)!=3:
    raise SystemExit("usage: check-cross-chunk-quit.py PINNED_ADAPTER PINNED_CHECKOUT")
binary = Path(sys.argv[1]).resolve()
receipt = binary.with_name(binary.name + ".json")
pin = {"source_commit": "2246d8100a78d9ab7784a3907e5d95fb0e051c80",
       "calx_commit": "34c6db6258fa2dc92ddef2946e2702d3eb702c76"}
verify_native_receipt(receipt, binary, pin)
with adapter([str(binary)], Path(sys.argv[2]), 'calcite') as (p, hello):
    assert hello['probes']['distance']==1
    for name,new in phases:
        ops+=new
        req={'ops':ops+[['dump']]}
        status,meta,blobs=invoke(p,dict(type='run',id=name,case=name,probe='distance',input=req),[])
        assert status=='ok' and len(blobs)==1,(name,status,meta)
        out=read_snapshot(blobs[0],skip_output(ops,blobs[0]))
        sim=[out['sims'].get(k,33) for k in (A,B)]
        load=[out['holders'].get(k,(45,))[0] for k in (A,B)]
        simtickets=[sum(t[0]==4 for t in out['tickets'].get(k,[])) for k in (A,B)]
        print(name,*sim,*load,len(out['holders']),out['dropping'],*simtickets,sep=" ")
