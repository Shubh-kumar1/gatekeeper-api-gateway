import {randomUUID} from 'node:crypto'

async function proxyTime(res) {
  res.setHeader('X-Request-Id',randomUUID())
  const start=performance.now()
  try {
    const upstream=await fetch('https://gatekeeper-api-gateway.vercel.app/api/time',{
      redirect:'error',cache:'no-store',signal:AbortSignal.timeout(4000)
    })
    const data=await upstream.json()
    if(!upstream.ok || typeof data.utc!=='string' || !Number.isFinite(Date.parse(data.utc)))throw Error()
    res.setHeader('X-Upstream-Ms',String(Math.round(performance.now()-start)))
    return res.status(200).json({utc:data.utc})
  } catch (e) {
    return res.status(e.name==='TimeoutError'?504:502).json({message:'Time service unavailable'})
  }
}

export default async function handler(req,res) {
  res.setHeader('Cache-Control','no-store')
  if(req.query.route==='time' && req.method==='GET')
    return res.status(200).json({utc:new Date().toISOString()})
  if(req.query.route==='live/time' && req.method==='GET')return proxyTime(res)
  const hosted=process.env.VERCEL_PROJECT_PRODUCTION_URL==='gatekeeper-api-gateway.vercel.app'||req.headers.host==='gatekeeper-api-gateway.vercel.app'
  const origin=process.env.GK_MANAGEMENT || (hosted?'https://gatekeeper-management-5150.onrender.com':null)
  if(!origin || !/^https:\/\/[a-z0-9-]+\.onrender\.com\/?$/i.test(origin))
    return res.status(503).json({message:'Management service is not configured.'})
  const gateway=process.env.GK_GATEWAY || (hosted?'https://gatekeeper-gateway-gskq.onrender.com':null)
  const route=req.query.route
  if(route==='readiness' && req.method==='GET'){
    const check=async (url,service)=>{
      if(!url || !/^https:\/\/[a-z0-9-]+\.onrender\.com\/?$/i.test(url))return false
      try{
        const response=await fetch(new URL(service==='smart-gateway-service'?'/health/ready':'/health',url),{redirect:'error',signal:AbortSignal.timeout(4000)})
        const data=await response.json()
        return response.ok && response.headers.get('x-gatekeeper-service')===service &&
          (service==='api-management-service'?data.dbStatus==='UP':data.appStatus==='UP')
      }catch{return false}
    }
    const ready=await Promise.all([check(origin,'api-management-service'),check(gateway,'smart-gateway-service')])
    return res.status(ready.every(Boolean)?204:503).end()
  }
  if(typeof route!=='string'||! /^(auth|tenant|platform)\/[a-zA-Z0-9_-]+(\/[a-zA-Z0-9_-]+)*$/.test(route))
    return res.status(404).end()
  const method=req.method
  if(!['GET','POST','PUT','PATCH','DELETE'].includes(method))return res.status(405).end()
  const headers={}
  if(req.headers.authorization)headers.authorization=req.headers.authorization
  const body=method!=='GET'&&req.body!=null?JSON.stringify(req.body):undefined
  if(body)headers['Content-Type']='application/json'
  try {
    const result=await fetch(new URL('/api/'+route,origin),{method,headers,body,redirect:'error',signal:AbortSignal.timeout(10000)})
    if(result.status===204)return res.status(204).end()
    const data=await result.json()
    if(result.ok && route==='tenant/console' && data.gatewayOrigin==='https://gateway.invalid'){
      if(!gateway || !/^https:\/\/[a-z0-9-]+\.onrender\.com\/?$/i.test(gateway))
        return res.status(503).json({message:'Gateway URL is not configured.'})
      data.gatewayOrigin=new URL(gateway).origin
    }
    return res.status(result.status).json(data)
  } catch {
    return res.status(502).json({message:'Management service unavailable. Retry after the Render instance wakes up.'})
  }
}

