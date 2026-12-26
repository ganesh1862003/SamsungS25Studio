"""Export the trained scene model to ONNX: RGB 0..1 in, one probability per scene out. export.py <weights.pt> <out.onnx> [model] [size]"""
import sys,torch,timm,numpy as np,onnx
from head import C
w,out=sys.argv[1:3];name=sys.argv[3] if len(sys.argv)>3 else 'mobilenetv3_large_100';size=int(sys.argv[4]) if len(sys.argv)>4 else 224
m=timm.create_model(name,pretrained=False,num_classes=len(C),exportable=True);m.load_state_dict(torch.load(w));m.eval()
cfg=timm.data.resolve_model_data_config(timm.create_model('mobilenetv3_large_100.miil_in21k' if 'v3' in name else name))
class N(torch.nn.Module):
    def __init__(s):super().__init__();s.m=m;s.register_buffer('mean',torch.tensor(cfg['mean']).view(1,3,1,1).float());s.register_buffer('std',torch.tensor(cfg['std']).view(1,3,1,1).float())
    def forward(s,x):return torch.softmax(s.m((x-s.mean)/s.std),1)
n=N().eval();x=torch.rand(1,3,size,size)
torch.onnx.export(n,(x,),out,input_names=['image'],output_names=['scene'],opset_version=17,dynamo=False)
import onnxruntime as o
s=o.InferenceSession(out,providers=['CPUExecutionProvider']);print(cfg['mean'],cfg['std'],np.abs(s.run(None,{'image':x.numpy()})[0]-n(x).detach().numpy()).max());import os;print(os.path.getsize(out)/1e6,'MB')
