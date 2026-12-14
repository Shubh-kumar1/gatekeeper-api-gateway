from pathlib import Path
import yaml, kubernetes_validate
from openapi_spec_validator import validate
root = Path(__file__).resolve().parent
objects = {}
for name in ('stack','backup'):
    for doc in yaml.safe_load_all((root / (name+'.yaml')).read_text()):
        kubernetes_validate.validate(doc, '1.32.0', strict=True)
        key = doc['kind'],doc['metadata']['name']
        assert key not in objects
        objects[key] = doc['spec']
for name in ('gateway','analytics','management'):
    workload = objects['StatefulSet' if name=='gateway' else 'Deployment',name]
    svc = objects['Service',name]
    assert svc['selector']==workload['template']['metadata']['labels']
    assert svc['ports'][0]['targetPort']==workload['template']['spec']['containers'][0]['ports'][0]['containerPort']
assert objects['HorizontalPodAutoscaler','gateway']['scaleTargetRef']['name']=='gateway'
spec = yaml.safe_load((root.parent/'docs/openapi.yaml').read_text())
validate(spec)
print(len(objects),'Kubernetes resources and',len(spec['paths']),'OpenAPI paths validated')
