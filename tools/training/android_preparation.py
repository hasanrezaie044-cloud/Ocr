"""Versioned opt-in mirror of shipped CellPreparer.toModelInput: android_box_v1.

The existing Android implementation is the compatibility reference for the current
model. This module DOES NOT change train_final/evaluate defaults or model assets.
Use explicitly for parity checks and future training with recorded profile metadata.
Gaussian training and evaluation remain separate legacy profiles, not aliases.
No OpenCV blur/resize substitution: integer blur edges, Float32 thresholds,
Kotlin positive roundToInt and integer-box sampling are intentional.
"""
import math
import numpy as np

PROFILE = 'android_box_v1'

def ink_map(cell):
    a = np.asarray(cell)
    if a.ndim != 2 or a.dtype != np.uint8 or min(a.shape) < 1:
        raise ValueError('Expected nonempty uint8 grayscale image')
    h, w = a.shape
    radius = max(3, math.floor(max(3.0, w / 14.0) * 2 + 0.5))
    x = np.arange(w); lo = np.maximum(0, x-radius); hi = np.minimum(w, x+radius+1)
    sums = np.pad(np.cumsum(a, axis=1, dtype=np.int64), ((0,0),(1,0)))
    tmp = (sums[:,hi]-sums[:,lo]) // (hi-lo)
    y = np.arange(h); lo = np.maximum(0,y-radius); hi = np.minimum(h,y+radius+1)
    sums = np.pad(np.cumsum(tmp, axis=0, dtype=np.int64), ((1,0),(0,0)))
    bg = (sums[hi]-sums[lo]) // (hi-lo)[:,None]
    return np.maximum(bg-a.astype(np.int64),0).astype(np.float32)

def strip_border_rules(d):
    h,w = d.shape; out=d.copy(); peak=d.max()
    if peak <= 1: return out
    threshold=max(np.float32(14), np.float32(.28)*peak)
    def runs(v):
        edges=np.diff(np.r_[False,v,False].astype(np.int8))
        return zip(np.flatnonzero(edges==1),np.flatnonzero(edges==-1))
    for y in range(h):
        if y < np.float32(.16)*np.float32(h) or y > np.float32(.84)*np.float32(h):
            minimum=int(np.float32(.45)*np.float32(w))
            for start,end in runs(d[y]>=threshold):
                if end-start>=minimum: out[y,start:end]=0
    for x in range(w):
        if x < np.float32(.08)*np.float32(w) or x > np.float32(.92)*np.float32(w):
            minimum=int(np.float32(.72)*np.float32(h))
            for start,end in runs(d[:,x]>=threshold):
                if end-start>=minimum: out[start:end,x]=0
    return out

def to_model_input(cell):
    d=ink_map(cell)
    if d.max()<=1: return None
    d=strip_border_rules(d);peak=d.max()
    if peak<=1: return None
    ys,xs=np.where(d>=max(np.float32(8),np.float32(.28)*peak))
    if not len(xs): return None
    x0,x1=int(xs.min()),int(xs.max());y0,y1=int(ys.min()),int(ys.max())
    bw,bh=x1-x0+1,y1-y0+1
    if bw<2 and bh<2: return None
    scale=min(np.float32(100)/np.float32(bw),np.float32(30)/np.float32(bh))
    nw=max(1,math.floor(float(np.float32(bw)*scale)+.5));nh=max(1,math.floor(float(np.float32(bh)*scale)+.5))
    out=np.zeros((32,128),np.float32);ox=(128-nw)//2;oy=(32-nh)//2
    for ty in range(nh):
        sy0=y0+ty*bh//nh;sy1=y0+min(max(sy0-y0+1,(ty+1)*bh//nh),y1+1)
        for tx in range(nw):
            sx0=x0+tx*bw//nw;sx1=x0+min(max(sx0-x0+1,(tx+1)*bw//nw),x1+1)
            out[oy+ty,ox+tx]=np.sum(d[sy0:sy1,sx0:sx1],dtype=np.float32)/np.float32((sy1-sy0)*(sx1-sx0))
    peak=out.max()
    return out/peak if peak>0 else None
