// Run only against two local instances sharing the dedicated bench routes and Redis.
const assert=require('node:assert/strict')
const {randomUUID}=require('node:crypto')
const ports=[18500,18500]
async function send(i,route,body,key){
  const r=await fetch('http://127.0.0.1:'+ports[i%2]+'/edge-tools/'+route,{
    method:body?'POST':'GET',body,redirect:'error',signal:AbortSignal.timeout(7000),
    headers:key?{'Idempotency-Key':key,'Content-Type':'application/json'}:{}})
  return {status:r.status,body:await r.text(),replayed:r.headers.has('Idempotency-Replayed')}
}
async function run(){
  for(const i of [0,1])assert.equal((await send(i,'bench')).status,200)
  const limits=await Promise.all(Array.from({length:50},(_,i)=>send(i,'bench-limit')))
  assert.equal(limits.filter(x=>x.status===200).length,10)
  assert.equal(limits.filter(x=>x.status===429).length,40)
  const key=randomUUID(),body='{"operation":"reserve"}'
  const writes=await Promise.all(Array.from({length:40},(_,i)=>send(i,'bench-write',body,key)))
  const accepted=writes.filter(x=>x.status===200)
  const pending=writes.filter(x=>x.status===409)
  assert.equal(accepted.length+pending.length,40)
  assert.equal(accepted.filter(x=>!x.replayed).length,1)
  const replay=await send(1,'bench-write',body,key)
  assert.equal(replay.status,200)
  assert(replay.replayed)
  assert(accepted.every(x=>x.body===replay.body))
  assert.equal((await send(0,'bench-write','{"operation":"different"}',key)).status,409)
  console.log(JSON.stringify({instances:2,allowed:10,limited:40,original:1,pending:pending.length,replayed:accepted.length-1,changedBody:409}))
}
run().catch(err=>{console.error(err);process.exitCode=1})
