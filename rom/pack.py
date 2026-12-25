# Stores each distinct 4 KB block once, then gzips. flash-autopanel-os.ps1 rebuilds the image from this.
import hashlib, struct, subprocess, sys
src='autopanel-system.img'; B=4096
idx=[]; seen={}; uniq=[]; h=hashlib.sha256()
with open(src,'rb') as f, open('/tmp/u.bin','wb') as u:
    while True:
        b=f.read(B)
        if not b: break
        h.update(b); assert len(b)==B
        if not any(b): idx.append(0xffffffff); continue
        k=hashlib.blake2b(b,digest_size=16).digest()
        if k not in seen: seen[k]=len(seen); u.write(b)
        idx.append(seen[k])
with open('/tmp/p.bin','wb') as o: o.write(b'APD1'+struct.pack('<II',len(idx),len(seen))+struct.pack('<%dI'%len(idx),*idx))
open('sha','w').write(h.hexdigest()); print(len(idx)*B,len(seen)*B,h.hexdigest())
