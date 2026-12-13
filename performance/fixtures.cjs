// Provision only on the local development stack, using a tenant token from the environment.
const assert=require('node:assert/strict')
const token=process.env.BENCH_TENANT_TOKEN
assert(token,'Set BENCH_TENANT_TOKEN')
async function api(method,path,body){
 const response=await fetch('http://127.0.0.1:18300/api/tenant/'+path,{
   method,redirect:'error',signal:AbortSignal.timeout(10000),
   headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},
   body:body?JSON.stringify(body):undefined})
 if(!response.ok)throw Error(method+' '+path+' returned '+response.status)
 return response.json()
}
async function main(){
 const disable=process.argv[2]==='disable'
 const existing=await api('GET','routes')
 for(const routeId of ['bench','bench-limit','bench-write','bench-cache']){
   const write=routeId==='bench-write'
   const config={routeId,name:routeId,pathPattern:'/edge-tools/'+routeId,
     targetBaseUrl:'http://127.0.0.1:18303',targetPathPrefix:'/products',active:true,
     responseTimeoutMs:3000,allowedMethods:[write?'POST':'GET'],idempotencyEnabled:write,
     requestsPerMinute:routeId==='bench-limit'?10:null}
   let route=existing.find(r=>r.routeId===routeId)
   if(route){
     for(const field of Object.keys(config).filter(k=>k!=='active')){
       assert.deepEqual(route[field],config[field],'Existing route differs: '+routeId+' '+field)
     }
     if(route.active===disable)route=await api('PATCH','routes/'+route.id+'/status',{active:!disable})
   }else if(!disable)route=await api('POST','routes',config)
   if(disable)continue
   const policy=await api('GET','releases/'+route.id)
   assert.equal(Number(policy.quota),0,'Use a dedicated tenant without quotas')
   assert.equal(Number(policy.state.weight||0),0,'Disable candidate traffic first')
   if(routeId==='bench-cache'){
     await api('PUT','releases/'+route.id,{weight:0,ttl:60,version:policy.version,revision:policy.state.revision||'0'})
   }else assert.equal(Number(policy.state.ttl||0),0,'Disable caching on forwarding paths')
 }
 console.log('Benchmark routes '+(disable?'disabled':'ready')+'. Allow one route refresh interval.')
}
main().catch(e=>{console.error(e.message);process.exitCode=1})
