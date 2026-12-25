import hashlib,struct,gzip,json,sys
a_,b_,out=sys.argv[1:]; B=4096; o=open(a_,'rb'); n=open(b_,'rb'); idx=[]; data=[]; ho=hashlib.sha256(); hn=hashlib.sha256(); i=0
while True:
    a=o.read(B); b=n.read(B)
    if not a and not b: break
    assert len(a)==len(b)==B
    ho.update(a); hn.update(b)
    if a!=b: idx.append(i); data.append(b)
    i+=1
z=gzip.compress(b'APU1'+struct.pack('<I',len(idx))+struct.pack('<%dI'%len(idx),*idx)+b''.join(data),9,mtime=0); open(out,'wb').write(z)
json.dump({'old':ho.hexdigest(),'new':hn.hexdigest(),'patch':hashlib.sha256(z).hexdigest()},open('upd.json','w')); print(len(idx),len(z),open('upd.json').read())
