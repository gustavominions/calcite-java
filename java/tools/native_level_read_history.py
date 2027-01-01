#!/usr/bin/env python3
"""Pinned native world_folder cross-read of RescueLevelReplacementCutTest startup export."""
import json,struct,subprocess,hashlib,argparse
from pathlib import Path
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('native_adapter',type=Path)
parser.add_argument('witness',type=Path)
parser.add_argument('native_checkout',type=Path)
args=parser.parse_args()
w=args.witness.resolve()
prefix=(w/'prefix').read_bytes();restored=(w/'restored').read_bytes()
complete=(w/'complete').read_bytes();damaged=(w/'damaged').read_bytes();foreign=(w/'unrelated').read_bytes()
assert hashlib.sha256(args.native_adapter.read_bytes()).hexdigest()=='563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d'
p=subprocess.Popen([str(args.native_adapter.resolve())],stdin=subprocess.PIPE,stdout=subprocess.PIPE,cwd=args.native_checkout)
def req(h,bs=()):
    h={**h,'blobs':list(map(len,bs))}
    b=json.dumps(h,separators=(',',':')).encode()
    p.stdin.write(struct.pack('>I',len(b))+b+b''.join(bs));p.stdin.flush()
    n=struct.unpack('>I',p.stdout.read(4))[0]; h=json.loads(p.stdout.read(n))
    return h,[p.stdout.read(n) for n in h.get('blobs',[])]
assert req({'type':'hello','protocol':1})[0]['probes']['world_folder']==6
def run(i,primary,backup,wants_restore):
    ops=[]
    bs=[]
    for name,data in [('level.dat',primary),('level.dat_old',backup)]:
        if data is not None:
            ops.append(['put',name,len(bs)]);bs.append(data)
    ops += [['open'],['load'],['close']]
    h,blobs=req({'type':'run','id':i,'probe':'world_folder','case':'prefix-history-'+str(i),'input':{'ops':ops}},bs)
    assert h['status']=='ok',h
    b=blobs[0];at=0
    def take(n):
        nonlocal at
        x=b[at:at+n];at+=n;return x
    def integer():return struct.unpack('>i',take(4))[0]
    def string():return take(integer()).decode()
    def lines():return [(take(1)[0],string()) for _ in range(integer())]
    assert not lines()
    # puts produce zero-count logs; open does too.
    for _ in range(len(bs)-1):assert not lines()
    assert not lines();assert take(1)==b'\x01'
    log=lines();assert take(1)==b'\x01';data=take(integer())
    close=lines();files={}
    for j in range(integer()):
        name=string();kind=take(1)[0];files[name]=(kind,take(integer()) if kind!=1 else b'')
    assert at==len(b),(at,len(b))
    if wants_restore:
        assert len(log)==2,log
        assert files['level.dat']==(0,prefix) and prefix==restored
        assert 'level.dat_old' not in files
        archive=[v for k,v in files.items() if k.startswith('level.dat_corrupted_')]
        assert archive==([] if primary is None else [(0,primary)]),archive
        print(i,'exact native previous restore',len(prefix),hashlib.sha256(prefix).hexdigest(),len(log),'log rows')
    else:
        assert not log and data==b'\x0a\x00\x00\x00',data.hex()
        assert files['level.dat_old']==(0,prefix)
        assert not any(k.startswith('level.dat_corrupted_') for k in files)
        print(i,'native readable nonlevel compound not replaced; known previous untouched')
run(1,None,prefix,True);run(2,damaged,prefix,True);run(3,foreign,prefix,False)
assert req({'type':'bye'})[0]['type']=='bye'
assert p.wait()==0
