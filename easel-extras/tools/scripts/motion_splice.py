import json, sys, copy, os
D = '/home/claude/motion'
base = json.load(open(f'{D}/unet_base.json'))
ops, T = base['oplists'], base['tensorName']
BASE_SIZE = 908377536
mods = [m['name'] for m in json.load(open(f'{D}/modules.json'))]
# insertion tensors (diffusers UNetMotionModel order)
def ins(name):
    b, _, k = name.split('.')[0:3] if False else (None, None, None)
P = {}
for i in range(3):
    for j in range(2): P[f'down_blocks.{i}.motion_modules.{j}'] = f'/down_blocks.{i}/attentions.{j}/Add_output_0'
for j in range(2): P[f'down_blocks.3.motion_modules.{j}'] = f'/down_blocks.3/resnets.{j}/Div_output_0'
P['mid_block.motion_modules.0'] = '/mid_block/attentions.0/Add_output_0'
for j in range(3): P[f'up_blocks.0.motion_modules.{j}'] = f'/up_blocks.0/resnets.{j}/Div_output_0'
for i in (1, 2, 3):
    for j in range(3): P[f'up_blocks.{i}.motion_modules.{j}'] = f'/up_blocks.{i}/attentions.{j}/Add_output_0'
SWAP = os.environ.get('FMT', 'c4')   # c4: insertion tensors are NC4HW4
idx = {n: i for i, n in enumerate(T)}
wout = open(f'{D}/motion.weight', 'wb'); wpos = 0
for k, name in enumerate(mods):
    t_in = idx[P[name]]
    m = json.load(open(f'{D}/{name}.json'))
    mops, mT = m['oplists'], m['tensorName']
    off = len(T)
    pre = f'/mm{k}'
    T.extend(pre + n for n in mT)
    # module weights
    wb = open(f'{D}/{name}.mnn.weight', 'rb').read(); wout.write(wb)
    new = []
    x_out = None
    for o in mops:
        o = copy.deepcopy(o)
        if o['type'] == 'Input':
            x_out = o['outputIndexes'][0] + off
            continue
        if 'inputIndexes' in o: o['inputIndexes'] = [i + off for i in o['inputIndexes']]
        if 'outputIndexes' in o: o['outputIndexes'] = [i + off for i in o['outputIndexes']]
        o['name'] = pre + o['name']
        e = (o.get('main') or {}).get('external')
        if e: e[0] += BASE_SIZE + wpos
        new.append(o)
    wpos += len(wb)
    y = mT.index('y') + off
    if SWAP == 'c4':
        cin = {'inputIndexes': [t_in], 'main_type': 'TensorConvertInfo', 'main': {'source': 'NC4HW4', 'dest': 'NCHW'},
               'name': pre + '/x_cvt', 'outputIndexes': [x_out], 'type': 'ConvertTensor', 'defaultDimentionFormat': 'NHWC'}
        T.append(pre + '/y_c4'); y4 = len(T) - 1
        cout = {'inputIndexes': [y], 'main_type': 'TensorConvertInfo', 'main': {'source': 'NCHW', 'dest': 'NC4HW4'},
                'name': pre + '/y_cvt', 'outputIndexes': [y4], 'type': 'ConvertTensor', 'defaultDimentionFormat': 'NHWC'}
        block = [cin] + new + [cout]; result = y4
    else:
        # identity copy x <- t_in via Reshape-free trick: rewire module consumers of x to t_in
        for o in new:
            o['inputIndexes'] = [t_in if i == x_out else i for i in o['inputIndexes']]
        block = new; result = y
    # rewire downstream consumers of t_in (ops after producer, excluding our block)
    pi = [n for n, o in enumerate(ops) if t_in in (o.get('outputIndexes') or [])][0]
    for o in ops[pi + 1:]:
        if 'inputIndexes' in o: o['inputIndexes'] = [result if i == t_in else i for i in o['inputIndexes']]
    ops[pi + 1:pi + 1] = block
    idx = {n: i for i, n in enumerate(T)}
base['tensorNumber'] = len(T)
wout.close()
json.dump(base, open(f'{D}/unet_motion.json', 'w'))
print('ops', len(ops), 'tensors', len(T), 'motion weight bytes', wpos)
