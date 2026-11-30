import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript} from '@vue/compiler-sfc'
import ts from 'typescript'
import * as Vue from 'vue'

const settle=async()=>{await Vue.nextTick();await new Promise(resolve=>setImmediate(resolve));await Vue.nextTick()}
const row=(id,metres)=>({shopId:id,name:`合成测试网点${id}`,address:`合成地址${id}号`,status:'READY',metres,seconds:60})
const ready=()=>({id:'synthetic-plan',status:'READY',message:'合成比较完成',source:'ACCIDENT',inputAddress:'广州市天河区测试入口10号',expiresAt:new Date(Date.now()+120000).toISOString(),location:{address:'合成准确入口',point:{latitude:23,longitude:113}},selectedShopId:1,recommendation:{queryId:'synthetic-query',complete:true,shops:{page:1,size:20,total:2,records:[row(1,1000),row(2,2000)]}}})
const ambiguous=()=>({...ready(),status:'NEEDS_REVIEW',message:'地址有多个可能位置',parkingRegionId:3,location:null,recommendation:null,selectedShopId:null})
const landmark=(token='synthetic-place',status='REQUIRES_CONFIRMATION')=>({token,candidate:{address:'广东省深圳市福田区益田路5033号 · 平安金融中心',point:{latitude:22.533074,longitude:114.055674},status,mock:false}})
function mount(t,post,options={}){
 const calls=[],regionCalls=[],events=[],storage=options.storage??new Map()
 Object.defineProperty(globalThis,'sessionStorage',{value:{getItem:k=>storage.get(k)??null,setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k)},configurable:true})
 const client={get:async(...args)=>{if(args[0]==='/work-orders/accident-districts'){regionCalls.push(args);return {data:{data:(typeof options.regions==='function'?await options.regions(...args):options.regions)??{total:3,records:[{id:3,name:'广东省 / 广州市 / 天河区'},{id:8,name:'广东省 / 深圳市 / 福田区'},{id:9,name:'广东省 / 深圳市 / 宝安区'}]}}}};calls.push(['get',...args]);return {data:{data:args[0]==='/maps/simulation-shops'?{page:1,size:20,total:2,records:[{...row(1,null),status:'NOT_CALCULATED'},{...row(2,null),status:'NOT_CALCULATED'}]}:ready()}}},post:async(...args)=>{calls.push(['post',...args]);return {data:{data:await post(...args)}}}}
 const {descriptor}=parse(readFileSync(new URL('../src/features/workorders/AutomaticDispatchPanel.vue',import.meta.url),'utf8'))
 let code=ts.transpileModule(compileScript(descriptor,{id:'automatic-test'}).content,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText
 code=code.replace(/import\s*\{([^}]+)\}\s*from\s*['"]vue['"];?/g,(_,names)=>`const {${names.replace(/\s+as\s+/g,':')}}=Vue;`)
 code=code.replace(/import\s*\{\s*httpClient,\s*currentUser\s*\}\s*from[^\n]+/g,'const httpClient=client,currentUser={value:{id:99}};')
 code=code.replace(/import\s*\{\s*ElMessageBox\s*\}\s*from[^\n]+/g,'const ElMessageBox={prompt:async()=>{throw Error("No unexpected prompt")}};')
 code=code.replace(/import\s*\{\s*ApiError\s*\}\s*from[^\n]+/g,'class ApiError extends Error{}')
 code=code.replace(/import\s*\{\s*mapStatus\s*\}\s*from[^\n]+/g,'const mapStatus=x=>x;')
 code=code.replace(/import\s+AmapLocationMap\s+from[^\n]+/g,'const AmapLocationMap={};').replace('export default','return')
 code=code.replace(/import\s+DirectoryDispatchPanel\s+from[^\n]+/g,'const DirectoryDispatchPanel={};')
 code=code.replace(/import\s+AccidentDistrictReview\s+from[^\n]+/g,'const AccidentDistrictReview={};')
 const component=new Function('Vue','client',code)(Vue,client);component.render=()=>null
 const renderer=Vue.createRenderer({createComment:()=>({}),insert(){},remove(){},parentNode:()=>null,nextSibling:()=>null})
 const props=Vue.reactive({caseId:'synthetic-case',simulationDestinations:options.simulationDestinations??false,order:{version:1,status:'PENDING_DISPATCH',accidentAddress:'广州市天河区测试入口10号',...options.order}})
 const app=renderer.createApp(component,{...props,onChanged:value=>events.push(['changed',value])});app.mount({});t.after(()=>app.unmount())
 return {state:app._instance.setupState,calls,regionCalls,events,storage,props}
}
test('ambiguous landmark waits for explicit paged search and chosen point verification without dispatching',async t=>{
 const f=mount(t,async(path,body)=>path==='/maps/locations/places'?{page:body.page,hasMore:body.page===1,records:[landmark()]}:body.point?ready():ambiguous(),{order:{accidentAddress:'福田区平安大厦'}})
 await settle();assert.equal(f.calls.length,1);assert.equal(f.state.canDispatch,false)
 await f.state.searchPlaces();assert.deepEqual(f.calls.at(-1)[2],{districtId:3,keywords:'福田区平安大厦',page:1})
 assert.equal(f.state.point,undefined);assert.equal(f.state.selected,undefined)
 await f.state.searchPlaces(2);assert.equal(f.state.places.page,2)
 await f.state.choosePlace(f.state.places.records[0])
 assert.deepEqual(f.calls.at(-1)[2].point,landmark().candidate.point);assert.equal(f.calls.at(-1)[2].retry,true)
 assert.equal(f.state.address,'福田区平安大厦');assert.equal(f.calls.at(-1)[2].corrected,true)
 assert.equal(f.calls.some(c=>c[1].endsWith('/dispatch')),false);assert.deepEqual(f.events,[])
})

test('foreign, mock, expired and stale landmark candidates cannot start point verification',async t=>{
 const entries=[landmark(),landmark('foreign','REGION_MISMATCH'),{...landmark('mock'),candidate:{...landmark().candidate,mock:true}}]
 const f=mount(t,async(path)=>path==='/maps/locations/places'?{page:1,hasMore:false,records:entries}:ambiguous());await settle();await f.state.searchPlaces()
 await f.state.choosePlace(entries[1]);await f.state.choosePlace(entries[2]);assert.equal(f.calls.length,2)
 f.state.plan={...ambiguous(),expiresAt:new Date(Date.now()-1000).toISOString()};f.state.now=Date.now();await f.state.choosePlace(entries[0]);assert.equal(f.calls.length,2)
 f.state.changeAddress('福田区新的测试地址');await f.state.choosePlace(entries[0]);assert.equal(f.calls.length,2);assert.equal(f.state.places,undefined)
})

test('changed input discards late place search and failed searches retain input without retry',async t=>{
 let finish;const f=mount(t,async(path)=>path==='/maps/locations/places'?new Promise(resolve=>{finish=resolve}):ambiguous());await settle()
 const search=f.state.searchPlaces();await f.state.searchPlaces();assert.equal(f.calls.length,2)
 f.state.changeAddress('福田区新的测试地址');finish({page:1,hasMore:false,records:[landmark()]});await search
 assert.equal(f.state.places,undefined);assert.equal(f.state.address,'福田区新的测试地址');assert.equal(f.state.placeBusy,false)
 const failed=mount(t,async(path)=>{if(path==='/maps/locations/places')throw Error('地图请求过于频繁');return ambiguous()});await settle();await failed.state.searchPlaces()
 assert.equal(failed.calls.length,2);assert.match(failed.state.placeError,/过于频繁/);assert.equal(failed.state.address,'广州市天河区测试入口10号');assert.equal(failed.state.placeBusy,false)
})

test('the three-character landmark can be searched, selected and sent for point verification',async t=>{
 const f=mount(t,async(path,body)=>path==='/maps/locations/places'?{page:1,hasMore:false,records:[landmark()]}:body.point?ready():{...ambiguous(),parkingRegionId:9},{order:{accidentAddress:''}})
 await settle();f.state.changeCity('深圳市');f.state.changeDistrict('9');f.state.changeAddress('壹方城')
 assert.equal(f.state.validAddress,true);assert.equal(f.state.pickupPending,true)
 await f.state.prepare()
 assert.equal(f.calls[0][2].address,'壹方城');assert.equal(f.calls[0][2].districtId,9);assert.equal(f.state.pickupPending,false)
 await f.state.searchPlaces()
 assert.deepEqual(f.calls[1][2],{districtId:9,keywords:'壹方城',page:1})
 await f.state.choosePlace(f.state.places.records[0])
 assert.deepEqual(f.calls[2][2].point,landmark().candidate.point)
})

test('a city-only accident region allows an independent street search and needs accident review before directory dispatch',async t=>{
 const f=mount(t,async()=>({...ambiguous(),parkingRegionId:8,location:ready().location}),{order:{accidentRegionId:2,accidentAddress:''}})
 await settle();assert.equal(f.state.districtId,undefined);assert.equal(f.state.accidentReady,false)
 f.state.changeCity('深圳市');f.state.changeDistrict('8');f.state.changeAddress('福华一路')
 await f.state.prepare()
 assert.equal(f.calls[0][2].districtId,8);assert.equal(f.state.plan.location.address,ready().location.address);assert.equal(f.state.accidentReady,false)
 f.props.order.accidentRegionId=3;f.props.order.version++
 await settle();assert.equal(f.state.accidentReady,true);assert.equal(f.state.address,'福华一路');assert.equal(f.state.districtId,8)
})

test('accepted address starts once; repeated unchanged searches do not repeat geocoding',async t=>{
 const f=mount(t,async()=>ready());await settle();await f.state.prepare();await f.state.prepare()
 assert.equal(f.calls.length,1);assert.equal(f.calls[0][2].corrected,true);assert.equal(f.state.selected,1);assert.equal(f.state.canDispatch,true)
 assert.equal(f.calls.some(c=>/dispatch-location|accident-district|\/dispatch$/.test(c[1])),false)
})
test('empty first address waits for completed pickup input without selecting accident edit mode',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentAddress:''}});await settle();assert.equal(f.calls.length,0)
 f.state.changeAddress('');await f.state.prepare();assert.equal(f.calls.length,0)
 f.state.changeAddress('广州市天河区测试入口20号');await f.state.prepare();await f.state.prepare();assert.equal(f.calls.length,1);assert.equal(f.calls[0][2].corrected,true)
})
test('changed pickup rejects a late old result and keeps failed input for explicit retry',async t=>{
 let finish;const f=mount(t,()=>new Promise(resolve=>{finish=resolve}));await settle()
 f.state.changeAddress('深圳市福田区合成入口20号');finish(ready());await settle()
 assert.equal(f.state.plan,undefined);assert.equal(f.state.selected,undefined);assert.equal(f.state.address,'深圳市福田区合成入口20号');assert.equal(f.state.canDispatch,false)
})
test('partial comparison never preselects a nearest shop and failed plans require explicit retry',async t=>{
 let count=0;const f=mount(t,async()=>{count++;return count===1?{...ready(),status:'PARTIAL',selectedShopId:null}:{...ready(),status:'NEEDS_REVIEW',selectedShopId:null,recommendation:null}});await settle()
 assert.equal(f.state.selected,undefined);assert.equal(f.state.canDispatch,false);f.state.choose(row(2,2000));assert.equal(f.state.selected,2)
 await f.state.prepare(true);assert.equal(f.state.selected,undefined);await f.state.prepare();assert.equal(count,2)
})
test('same valid plan restores a chosen shop across remount without reverting to nearest',async t=>{
 const f=mount(t,async()=>ready());await settle();f.state.choose(row(2,2000));assert.equal(f.state.selected,2)
 const next=mount(t,async()=>ready(),{storage:f.storage});await settle();assert.equal(next.state.selected,2);assert.equal(next.state.selectedShop.shopId,2)
})
test('one final action carries current manual choice and a stable idempotency key; expired plan is blocked',async t=>{
 let finish;const f=mount(t,async(path)=>path.endsWith('/dispatch')?new Promise(resolve=>{finish=resolve}):ready());await settle()
 f.state.choose(row(2,2000));const pending=f.state.dispatch();await f.state.dispatch();assert.equal(f.calls.length,2)
 const submission=f.calls[1];assert.equal(submission[1],'/maps/cases/synthetic-case/automatic-dispatch/synthetic-plan/dispatch');assert.equal(submission[2].shopId,2);assert.equal(submission[3].headers['Idempotency-Key'],'automatic-dispatch-synthetic-plan')
 const dispatched={id:'synthetic-case',status:'PENDING_ACCEPTANCE'};finish(dispatched);await pending;assert.deepEqual(f.events,[['changed',dispatched]])
 f.state.plan={...ready(),expiresAt:new Date(Date.now()-1000).toISOString()};f.state.now=Date.now();assert.equal(f.state.canDispatch,false)
})

test('simulation catalog is visible before geocoding and map selection follows the always-visible list',async t=>{
 let finish;const f=mount(t,()=>new Promise(resolve=>{finish=resolve}),{simulationDestinations:true});await settle()
 assert.equal(f.state.visibleShops.records.length,2);assert.equal(f.state.visibleShops.records[0].metres,null)
 finish({...ready(),simulation:true});await settle();f.state.chooseFromMap(2);assert.equal(f.state.selected,2);assert.equal(f.state.selectedShop.shopId,2)
 const source=readFileSync(new URL('../src/features/workorders/AutomaticDispatchPanel.vue',import.meta.url),'utf8')
 assert.match(source,/<AmapLocationMap auto-load/);assert.doesNotMatch(source,/<details class="map-correction"|v-if="changingShop/)
})
test('rough location preserves its accuracy and selected shop while allowing dispatch',async t=>{
 const f=mount(t,async()=>({...ready(),status:'APPROXIMATE',approximate:true,simulation:true}));await settle()
 assert.equal(f.state.selected,1);assert.equal(f.state.plan.location.point.longitude,113);assert.equal(f.state.canDispatch,true)
 f.state.changeAddress('广州市天河区补充后的事故地点20号');await f.state.prepare();assert.equal(f.calls.at(-1)[2].corrected,true);assert.equal(f.calls.at(-1)[2].address,'广州市天河区补充后的事故地点20号')
})
test('correcting a map point always uses pickup edit mode',async t=>{
 const f=mount(t,async()=>ready());await settle();f.state.changeAddress('广州市天河区已补充事故入口30号');f.state.pickPoint({latitude:23.1,longitude:113.1});await f.state.prepare()
 assert.equal(f.calls.at(-1)[2].corrected,true);assert.deepEqual(f.calls.at(-1)[2].point,{latitude:23.1,longitude:113.1})
})
test('a late previous-plan response cannot clear a newer manual shop selection',async t=>{
 let count=0,oldFinish,newFinish
 const f=mount(t,async()=>{count++;if(count===1)return ready();return new Promise(resolve=>{if(count===2)oldFinish=resolve;else newFinish=resolve})});await settle()
 const old=f.state.prepare(true);f.state.changeAddress('广州市天河区新的事故入口40号');const current=f.state.prepare();newFinish({...ready(),id:'new-plan'});await current;f.state.choose(row(2,2000))
 oldFinish({...ready(),id:'old-plan'});await old;assert.equal(f.state.plan.id,'new-plan');assert.equal(f.state.selected,2)
})

 test('a missing location or an uncalculated destination never opens dispatch',async t=>{
 const f=mount(t,async()=>({...ready(),location:null,status:'APPROXIMATE',approximate:true}));await settle();assert.equal(f.state.canDispatch,false)
 f.state.plan=ready();f.state.selectedShop={...row(1,null),status:'NOT_CALCULATED'};assert.equal(f.state.canDispatch,false)
})


test('saved pickup location is measured with its own district and never submitted as an accident edit',async t=>{
 const f=mount(t,async()=>ready(),{order:{dispatchAddressConfirmed:true,parkingAddress:'合成接车街道10号',parkingRegionId:8,accidentRegionId:3}});await settle()
 assert.equal(f.calls[0][2].address,'合成接车街道10号');assert.equal(f.calls[0][2].corrected,true);assert.equal(f.calls[0][2].districtId,8)
 const original=f.props.order.accidentAddress
 f.state.changeAddress('深圳市福田区新的接车入口20号');await f.state.prepare()
 assert.equal(f.calls.at(-1)[2].corrected,true);assert.equal(f.calls.at(-1)[2].districtId,8);assert.equal(f.props.order.accidentAddress,original)
 assert.equal(f.calls.some(c=>/accident-district|dispatch-location|\/dispatch$/.test(c[1])),false)
})

test('legacy accident-mode draft migrates to pickup mode with a new request key and no stale plan reuse',async t=>{
 const legacyKey='synthetic-legacy-accident-key'
 const storage=new Map([['dispatch-draft:99:synthetic-case:1',JSON.stringify({address:'深圳市福田区旧草稿接车地址',corrected:false,planId:'old-accident-plan',selected:2,requestKey:legacyKey,expires:Date.now()+600000})]])
 const f=mount(t,async()=>ready(),{storage});await settle()
 assert.equal(f.calls[0][2].corrected,true);assert.notEqual(f.calls[0][2].requestKey,legacyKey);assert.equal(f.calls[0][2].address,'深圳市福田区旧草稿接车地址')
 assert.equal(f.state.selected,1)
})


test('initial pickup automatically fills incident region and address, with a map above editable fields',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle()
 assert.equal(f.state.city,'广州市');assert.equal(f.state.districtId,3)
 assert.equal(f.calls[0][2].address,f.props.order.accidentAddress);assert.equal(f.calls[0][2].districtId,3)
 assert.equal(f.regionCalls.length,1)
 const source=readFileSync(new URL('../src/features/workorders/AutomaticDispatchPanel.vue',import.meta.url),'utf8')
 assert.ok(source.indexOf('<AmapLocationMap')<source.indexOf('<form class="pickup-fields"'))
 assert.doesNotMatch(source,/@blur|<dt>事故地点|事故地址（|修改接车地点/)
 assert.match(source,/<button class="dispatch-confirm" type="submit"/)
 const wrapper=readFileSync(new URL('../src/features/workorders/DispatchLocation.vue',import.meta.url),'utf8')
 assert.doesNotMatch(wrapper,/<summary>事故信息/)
})

test('editing a street keeps pickup district, waits for search and invalidates previous distances',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle()
 f.state.changeAddress('合成接车路66号')
 assert.equal(f.calls.length,1);assert.equal(f.state.canDispatch,false);assert.equal(f.state.plan,undefined)
 await f.state.prepare();assert.equal(f.calls.at(-1)[2].districtId,3)
 assert.equal(f.calls.at(-1)[2].address,'合成接车路66号');assert.equal(f.calls.at(-1)[2].corrected,true)
 assert.equal(f.props.order.accidentRegionId,3)
})

test('moving pickup to another city requires its county, restores chosen region and retains accident facts',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle()
 f.state.changeCity('深圳市');f.state.changeAddress('合成接车路88号');await f.state.prepare()
 assert.equal(f.calls.length,1);assert.match(f.state.error,/区县/)
 f.state.changeDistrict('8');await f.state.prepare()
 assert.equal(f.calls.at(-1)[2].districtId,8);assert.equal(f.state.city,'深圳市')
 const next=mount(t,async()=>ready(),{order:{accidentRegionId:3},storage:f.storage});await settle()
 assert.equal(next.state.city,'深圳市');assert.equal(next.state.districtId,8);assert.equal(next.calls[0][2].districtId,8)
 assert.equal(next.props.order.accidentRegionId,3)
})

test('a complete new address selects its own pickup county without changing accident data',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle()
 f.state.changeAddress('深圳市宝安区合成接车路99号');assert.equal(f.state.city,'深圳市');assert.equal(f.state.districtId,9)
 await f.state.prepare();assert.equal(f.calls.at(-1)[2].districtId,9);assert.equal(f.props.order.accidentRegionId,3)
})


test('paged county catalog preselects a saved pickup on a later page',async t=>{
 const records=Array.from({length:101},(_,i)=>({id:i+1,name:`广东省 / 合成市 / 合成区${i+1}`}))
 const f=mount(t,async()=>ready(),{order:{dispatchAddressConfirmed:true,parkingAddress:'接车入口10号',parkingRegionId:101,accidentRegionId:3},regions:async(path,config)=>({total:101,records:config.params.page===1?records.slice(0,100):records.slice(100)})})
 await settle();assert.equal(f.regionCalls.length,2);assert.equal(f.state.city,'合成市');assert.equal(f.state.districtId,101);assert.equal(f.calls[0][2].districtId,101)
})

test('late county metadata never overwrites a typed pickup or starts an unsolicited search',async t=>{
 let finish
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3},regions:()=>new Promise(resolve=>{finish=resolve})})
 f.state.changeAddress('新接车入口55号');finish({total:1,records:[{id:3,name:'广东省 / 广州市 / 天河区'}]});await settle()
 assert.equal(f.state.address,'新接车入口55号');assert.equal(f.calls.length,0);assert.equal(f.state.city,'广州市')
 await f.state.prepare();assert.equal(f.calls[0][2].address,'新接车入口55号');assert.equal(f.calls[0][2].districtId,3)
})


test('changing pickup county removes the previous address prefix so the old county cannot conflict',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3,accidentAddress:'广东省广州市天河区天河区 · 合成接车入口10号'}});await settle()
 f.state.changeCity('深圳市');f.state.changeDistrict('8')
 assert.equal(f.state.address,'合成接车入口10号');await f.state.prepare()
 assert.equal(f.calls.at(-1)[2].districtId,8);assert.equal(f.calls.at(-1)[2].address,'合成接车入口10号')
 assert.equal(f.props.order.accidentAddress,'广东省广州市天河区天河区 · 合成接车入口10号')
})


test('completed pickup text automatically resolves once after input debounce with the current county',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle()
 t.mock.timers.enable({apis:['setTimeout']})
 f.state.changeAddress('合成接车路20');t.mock.timers.tick(500);f.state.changeAddress('合成接车路20号')
 t.mock.timers.tick(899);await settle();assert.equal(f.calls.length,1)
 t.mock.timers.tick(1);await settle();assert.equal(f.calls.length,2);assert.equal(f.calls.at(-1)[2].address,'合成接车路20号');assert.equal(f.calls.at(-1)[2].districtId,3)
})

test('explicit pickup search cancels the pending automatic resolve instead of calling twice',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle();t.mock.timers.enable({apis:['setTimeout']})
 f.state.changeAddress('合成新的接车地点30号');await f.state.prepare();t.mock.timers.tick(1000);await settle();assert.equal(f.calls.length,2)
})


test('a completed user edit replaces an expired pickup attempt even when the final address matches the old draft',async t=>{
 const f=mount(t,async(path,body)=>body.retry?ready():{...ready(),status:'EXPIRED',location:null,recommendation:null,selectedShopId:null},{order:{accidentRegionId:3}});await settle();assert.equal(f.state.plan.status,'EXPIRED')
 t.mock.timers.enable({apis:['setTimeout']});f.state.changeAddress(f.state.address);t.mock.timers.tick(900);await settle()
 assert.equal(f.calls.at(-1)[2].retry,true);assert.equal(f.state.plan.status,'READY');assert.ok(f.state.plan.location)
})


test('Chinese IME composition does not resolve preedit text and submits only the confirmed address',async t=>{
 const f=mount(t,async()=>ready(),{order:{accidentRegionId:3}});await settle();t.mock.timers.enable({apis:['setTimeout']})
 f.state.startComposition();f.state.changeAddress('zhongwen尚未选字');t.mock.timers.tick(2000);await f.state.prepare();await settle();assert.equal(f.calls.length,1)
 f.state.finishComposition('合成学校北门');t.mock.timers.tick(900);await settle();assert.equal(f.calls.length,2);assert.equal(f.calls.at(-1)[2].address,'合成学校北门')
})
