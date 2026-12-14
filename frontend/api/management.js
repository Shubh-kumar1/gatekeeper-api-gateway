export default async function handler(req,res) {
  res.setHeader('Cache-Control','no-store')
  const origin=process.env.GK_MANAGEMENT
  if(!origin || !/^https:\/\/[a-z0-9-]+\.onrender\.com\/?$/i.test(origin))
    return res.status(503).json({message:'Management service is not configured.'})
  const route=req.query.route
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
    return res.status(result.status).json(data)
  } catch {
    return res.status(502).json({message:'Management service unavailable. Retry after the Render instance wakes up.'})
  }
}
