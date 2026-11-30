import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript} from '@vue/compiler-sfc'
import ts from 'typescript'
import * as Vue from 'vue'

const settle=async()=>{for(let i=0;i<4;i++){await Vue.nextTick();await new Promise(resolve=>setImmediate(resolve))}}
function component(file,client,DirectoryPanel={render:()=>null}){
 const {descriptor}=parse(readFileSync(new URL('../src/features/workorders/'+file,import.meta.url),'utf8'))
 let code=ts.transpileModule(compileScript(descriptor,{id:file,inlineTemplate:true}).content,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText
 code=code.replace(/import\s*\{([^}]+)\}\s*from\s*['"]vue['"];?/g,(_,names)=>`const {${names.replace(/\s+as\s+/g,':')}}=Vue;`)
 code=code.replace(/import\s*\{\s*httpClient(?:,\s*currentUser)?\s*\}\s*from[^\n]+/g,'const httpClient=client,currentUser={value:{id:9,roles:["ADMIN"]}};')
 code=code.replace(/import\s*\{\s*ElMessageBox\s*\}\s*from[^\n]+/g,'const ElMessageBox={};')
 code=code.replace(/import\s*\{\s*ApiError\s*\}\s*from[^\n]+/g,'class ApiError extends Error{};')
 code=code.replace(/import\s*\{\s*mapStatus\s*\}\s*from[^\n]+/g,'const mapStatus=x=>x;')
 code=code.replace(/import\s+AmapLocationMap\s+from[^\n]+/g,'const AmapLocationMap={render:()=>null};')
 code=code.replace(/import\s+AccidentDistrictReview\s+from[^\n]+/g,'const AccidentDistrictReview={render:()=>null};')
 code=code.replace(/import\s+DirectoryDispatchPanel\s+from[^\n]+/g,'const DirectoryDispatchPanel=DirectoryPanel;').replace('export default','return')
 return new Function('Vue','client','DirectoryPanel',code)(Vue,client,DirectoryPanel)
}
const walk=node=>[node,...(node.children??[]).flatMap(walk)]
const content=node=>(node.text??'')+(node.children??[]).map(content).join('')

test('real pickup and directory components automatically bind a changed address to new road ordering and reject the old batch',async t=>{
 t.mock.timers.enable({apis:['setTimeout']})
 const previousDocument=globalThis.document;globalThis.document={activeElement:null};t.after(()=>{if(previousDocument===undefined)delete globalThis.document;else globalThis.document=previousDocument})
 Object.defineProperty(globalThis,'sessionStorage',{value:{getItem:()=>null,setItem(){},removeItem(){}},configurable:true})
 const calls=[];let finishOld
 const entries=[{id:1,name:'合成门店甲',address:'合成门店甲地址',districtId:3,contactPhone:null},{id:2,name:'合成门店乙',address:'合成门店乙地址',districtId:3,contactPhone:null}]
 const comparison=(moved=false)=>({queryId:moved?'query-b':'query-a',pickupAddress:moved?'新接车地点B':'原接车地点A',status:moved?'READY':'RUNNING',processed:moved?2:1,total:2,message:'',expiresAt:new Date(Date.now()+7200000).toISOString(),shops:{page:1,size:20,total:2,records:moved?[{...entries[1],metres:700},{...entries[0],metres:4500}]:[{...entries[0],metres:1000},{...entries[1],metres:null,distanceStatus:'PENDING'}]}})
 const client={get:async(path)=>{calls.push(['get',path]);return {data:{data:path==='/work-orders/accident-districts'?{total:1,records:[{id:3,name:'广东省 / 深圳市 / 宝安区'}]}:path.endsWith('/workshop-directory')?{records:entries,total:2}:comparison(path.endsWith('query-b'))}}},post:async(path,body)=>{
  calls.push(['post',path,body]);let data
  if(path.endsWith('/automatic-dispatch')){const moved=body.address.includes('B');data={id:moved?'pickup-b':'pickup-a',inputAddress:body.address,status:'NEEDS_REVIEW',source:'CORRECTED',message:'合成定位',location:{address:moved?'新接车地点B':'原接车地点A',point:{latitude:moved?22.7:22.5,longitude:114.1}},expiresAt:new Date(Date.now()+600000).toISOString()}}
  else if(path.endsWith('/distance-queries'))data=comparison(body.planId==='pickup-b')
  else if(path.endsWith('/advance'))data=await new Promise(resolve=>{finishOld=resolve})
  else throw Error('Unexpected synthetic endpoint '+path)
  return {data:{data}}
 }}
 const Directory=component('DirectoryDispatchPanel.vue',client),Automatic=component('AutomaticDispatchPanel.vue',client,Directory)
 const root={children:[]}
 const renderer=Vue.createRenderer({
  createElement:tag=>({tag,tagName:tag.toUpperCase(),props:{},children:[],listeners:{},addEventListener(name,fn){this.listeners[name]=fn},removeEventListener(name){delete this.listeners[name]}}),createText:text=>({text,children:[]}),createComment:()=>({children:[]}),
  insert(node,parent,anchor){if(node.parent){const i=node.parent.children.indexOf(node);if(i>=0)node.parent.children.splice(i,1)}node.parent=parent;const at=anchor?parent.children.indexOf(anchor):-1;if(at>=0)parent.children.splice(at,0,node);else parent.children.push(node)},
  remove(node){if(node.parent){const i=node.parent.children.indexOf(node);if(i>=0)node.parent.children.splice(i,1)}},setElementText(node,text){node.text=text;node.children=[]},setText(node,text){node.text=text},patchProp(node,key,old,value){node.props[key]=value;if(key==='value')node.value=value},parentNode:node=>node.parent,nextSibling:node=>node.parent?.children[node.parent.children.indexOf(node)+1]??null
 })
 const app=renderer.createApp(Automatic,{caseId:'synthetic-case',order:{id:'synthetic-case',version:1,status:'PENDING_DISPATCH',accidentRegionId:3,accidentAddress:'原合成接车地址A'}});app.mount(root);t.after(()=>app.unmount())
 await settle();assert.match(content(root),/原接车地点A/)
 t.mock.timers.tick(500);await settle();assert.equal(typeof finishOld,'function')
 const input=walk(root).find(n=>n.tag==='input'&&n.props.id==='automatic-pickup')
 input.props.onCompositionstart();input.props.onInput({target:{value:'新合成接车地址B'}});await settle();assert.doesNotMatch(content(root),/1\.00 km/);assert.match(content(root),/等待新位置定位完成/);assert.doesNotMatch(content(root),/没有匹配/)
 t.mock.timers.tick(1000);await settle();assert.equal(calls.filter(c=>c[1].endsWith('/automatic-dispatch')).length,1)
 input.props.onCompositionend({target:{value:'新合成接车地址B'}});t.mock.timers.tick(900);await settle()
 const auto=calls.filter(c=>c[1].endsWith('/automatic-dispatch'));assert.equal(auto.length,2);assert.equal(auto[1][2].address,'新合成接车地址B');assert.equal(auto[1][2].districtId,3)
 assert.equal(calls.filter(c=>c[1].endsWith('/distance-queries')).at(-1)[2].planId,'pickup-b')
 finishOld(comparison(false));await settle()
 const list=walk(root).find(n=>n.props?.class==='entries');assert.match(content(list.children.find(n=>n.tag==='button')),/合成门店乙.*0\.70 km/);assert.match(content(root),/新接车地点B/);assert.doesNotMatch(content(root),/1\.00 km/)
})
