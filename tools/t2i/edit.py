import json,sys
g=json.load(open('/home/claude/sdxlconv/pkg/unet.json'))
ops=g['oplists']; names=g['tensorName']
idx={n:i for i,n in enumerate(names)}
def new_tensor(n): names.append(n); return len(names)-1
pts=[('adapter_0','/unet/down_blocks.0/downsamplers.0/conv/Conv_output_0',[1,320,64,64],True),
     ('adapter_1','/unet/down_blocks.1/attentions.1/Add_output_0',[1,640,64,64],False),
     ('adapter_2','/unet/down_blocks.2/attentions.1/Add_output_0',[1,1280,32,32],False),
     ('adapter_3','/unet/mid_block/resnets.1/Add_1_output_0',[1,1280,32,32],False)]
for name,tn,dims,c4 in pts:
    t=idx[tn]
    pos=next(i for i,o in enumerate(ops) if t in o.get('outputIndexes',[]))
    tin=new_tensor(name)
    new=[{"main_type":"Input","main":{"dims":dims,"dtype":"DT_FLOAT","dformat":"NCHW"},"name":name,"outputIndexes":[tin],"type":"Input","defaultDimentionFormat":"NHWC"}]
    src=tin
    if c4:
        tc=new_tensor(name+'___tr4')
        new.append({"inputIndexes":[tin],"main_type":"TensorConvertInfo","main":{"source":"NCHW","dest":"NC4HW4"},"name":name+'___tr4',"outputIndexes":[tc],"type":"ConvertTensor","defaultDimentionFormat":"NHWC"})
        src=tc
    tout=new_tensor(tn+'__plus_'+name)
    # every consumer of the old tensor now reads the sum
    n=0
    for o in ops:
        if t in o.get('inputIndexes',[]):
            o['inputIndexes']=[tout if x==t else x for x in o['inputIndexes']]; n+=1
    new.append({"inputIndexes":[t,src],"main_type":"BinaryOp","main":{"opType":"ADD","T":"DT_FLOAT","activationType":0},"name":tn+'__plus_'+name,"outputIndexes":[tout],"type":"BinaryOp","defaultDimentionFormat":"NHWC"})
    ops[pos+1:pos+1]=new
    print(name,'tensor',t,'consumers rewired',n)
g['tensorNumber']=len(names) if 'tensorNumber' in g else None
json.dump(g,open('unet_t2i.json','w'))
