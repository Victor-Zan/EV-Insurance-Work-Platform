import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript} from '@vue/compiler-sfc'
import ts from 'typescript'
import * as Vue from 'vue'
import {mayConfirm} from '../src/features/pricing/prices.ts'

function setup(path,props,deps){
 const {descriptor}=parse(readFileSync(new URL('../src/features/'+path,import.meta.url),'utf8'))
 let code=ts.transpileModule(compileScript(descriptor,{id:'submission-confirmation'}).content,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText
 code=code.replace(/import\s*\{([^}]+)\}\s*from\s*['"]([^'"]+)['"];?/g,(_,names,path)=>'const {'+names.replace(/\s+as\s+/g,':')+'}='+(path==='vue'?'__vue':'__deps')+';')
 code=code.replace(/import\s+(\w+)\s+from\s*['"][^'"]+['"];?/g,(_,name)=>'const '+name+'={};').replace('export default','return')
 const component=new Function('__vue','__deps',code)({...Vue,onMounted(){},onUnmounted(){}},deps),scope=Vue.effectScope(),events=[]
 const context=scope.run(()=>component.setup(Vue.reactive(props),{expose(){},emit(...args){events.push(args)}}))
 return {context,events,stop:()=>scope.stop()}
}

test('temporary shop registration confirms only on click; editing does not register and expired candidates stay blocked',async t=>{
 const calls=[],f=setup('materials/PublicWorkshopPanel.vue',{caseId:'synthetic-case',locationToken:'synthetic-location',parkingReady:true},{httpClient:{async post(path,body){calls.push({path,body});return {data:{data:{shopId:7,name:body.name,notice:'已登记'}}}}}});t.after(f.stop)
 const s=f.context
 s.settings.value={enabled:true,providerManaged:true};s.accept({queryId:'synthetic-query',expiresAt:new Date(Date.now()+60000).toISOString(),rows:[]})
 await s.createTemporary();assert.equal(calls.length,0)
 s.select({id:'synthetic-shop',name:'合成维修门店',address:'合成路测试入口',point:{longitude:113,latitude:23}})
 s.ownAddress.value='人工核实的合成地址';await Vue.nextTick();assert.equal(calls.length,0)
 await s.createTemporary();assert.deepEqual(calls[0],{path:'/maps/public-workshops/temporary-shop',body:{queryId:'synthetic-query',candidateId:'synthetic-shop',name:'合成维修门店',address:'人工核实的合成地址',verified:true}})
 assert.ok(f.events.some(([name,value])=>name==='choose'&&value?.shopId===7))
 s.result.value.expiresAt=new Date(Date.now()-1000).toISOString();await s.createTemporary();assert.equal(calls.length,1)
 assert.equal(calls.some(c=>c.path.includes('/dispatch')),false)
})

test('owner invitation retains the required reason and submits verification only on explicit invitation',async t=>{
 const calls=[],f=setup('account/OwnerInvitation.vue',{caseId:'synthetic-owner-case',version:4},{currentUser:Vue.ref({roles:['CUSTOMER_SERVICE']}),httpClient:{async post(path,body){calls.push({path,body});return {data:{data:{id:'synthetic-invitation'}}}}}});t.after(f.stop)
 const s=f.context;await s.invite();assert.match(s.error.value,/填写说明/);assert.equal(calls.length,0)
 s.reason.value=' 已核实本案归属 ';s.existing.value='99';assert.equal(calls.length,0)
 await s.invite();assert.deepEqual(calls[0],{path:'/work-orders/synthetic-owner-case/owner-invitation',body:{expectedVersion:4,verified:true,reason:'已核实本案归属',existingOwnerId:null}})
 s.busy.value=true;await s.invite();assert.equal(calls.length,1)
})

test('shop coordinates require complete data and retain the explicit synthetic flag when confirmed by saving',async t=>{
 const calls=[],f=setup('materials/ShopMapSettings.vue',{shopId:7,address:'合成地址'},{httpClient:{async post(path,body){calls.push({path,body});return {data:{data:{}}}},async get(){return {data:{data:{version:2}}}}}});t.after(f.stop)
 const s=f.context;await s.savePosition();assert.match(s.error.value,/请选择区县/);assert.equal(calls.length,0)
 s.district.value='3';s.longitude.value='113.123';s.latitude.value='23.456';assert.equal(calls.length,0)
 await s.savePosition();assert.deepEqual(calls[0],{path:'/maps/admin/shops/7/location',body:{districtId:3,longitude:'113.123',latitude:'23.456',gcj02Confirmed:true,synthetic:false}})
 s.synthetic.value=true;await s.savePosition();assert.equal(calls[1].body.synthetic,true);assert.equal(s.position.value.version,2)
})

test('price import requires a preview and confirms the chosen batch on click without an extra check',async t=>{
 const calls=[],navigation=[],f=setup('pricing/ImportView.vue',{}, {mayConfirm,priceTypes:{},useRouter:()=>({async push(path){navigation.push(path)}}),httpClient:{async post(path,body){calls.push({path,body});return {data:{data:{id:8}}}}}});t.after(f.stop)
 const s=f.context;await s.confirm();assert.equal(calls.length,0)
 s.preview.value={id:'synthetic-preview',errorRows:1};assert.equal(calls.length,0)
 s.busy.value=true;await s.confirm();assert.equal(calls.length,0);s.busy.value=false
 await s.confirm();assert.deepEqual(calls,[{path:'/pricing/imports/previews/synthetic-preview/confirm',body:{confirmed:true}}]);assert.deepEqual(navigation,['/pricing/batches/8'])
 s.select({target:{files:[new File(['synthetic'],'next.csv')]}});await s.confirm();assert.equal(calls.length,1);assert.equal(s.preview.value,null)
})


const manualResult=()=>({queryId:'synthetic-manual-query',expiresAt:new Date(Date.now()+60000).toISOString(),page:1,hasMore:false,excluded:0,rows:[{id:'synthetic-manual-row',name:'合成维修门店',point:{longitude:113,latitude:23},source:'MANUAL'}]})
const manualChoice={token:'synthetic-place',candidate:{address:'合成门店入口10号',city:'合成市',district:'合成区',status:'REQUIRES_CONFIRMATION',mock:false}}
function nameSearchSetup(t,post){
 const props=Vue.reactive({caseId:'synthetic-case',locationToken:'synthetic-parking',parkingReady:true,parkingDistrictId:7})
 const calls=[],client={async get(){return {data:{data:{enabled:true,providerManaged:true}}}},async post(path,body,config){calls.push({path,body,config});return {data:{data:await post(path,body)}}}}
 const f=setup('materials/PublicWorkshopPanel.vue',props,{httpClient:client});t.after(f.stop);f.context.settings.value={enabled:true,providerManaged:true};return {...f,props,calls}
}
test('name-only shop search reuses the parking district; explicit result selection adds once without dispatch',async t=>{
 const f=nameSearchSetup(t,async path=>path.endsWith('/places')?{records:[manualChoice]}:path.endsWith('/manual')?manualResult():{}),s=f.context
 s.openManual();assert.equal(f.calls.length,0);s.manualName.value='久阳电单车维修';await Vue.nextTick();await s.findManual()
 assert.deepEqual(f.calls[0].body,{districtId:7,keywords:'久阳电单车维修',page:1});assert.equal(f.calls.length,1)
 await s.chooseManual(s.manualChoices.value[0]);assert.deepEqual(f.calls.map(c=>c.path),['/maps/locations/places','/maps/locations/synthetic-place/confirm','/maps/public-workshops/manual'])
 assert.equal(f.calls[2].body.parkingToken,'synthetic-parking');assert.equal(f.calls[2].body.name,'久阳电单车维修');assert.equal(s.manualAdded.value[0],manualChoice.token)
 await s.chooseManual(s.manualChoices.value[0]);assert.equal(f.calls.length,3);assert.equal(f.calls.some(c=>/dispatch|temporary-shop/.test(c.path)),false)
})
test('changing the parking context discards an old name search without losing the typed name',async t=>{
 let finish;const f=nameSearchSetup(t,()=>new Promise(resolve=>{finish=resolve})),s=f.context
 s.manualName.value='合成维修门店';await Vue.nextTick();const pending=s.findManual();f.props.parkingDistrictId=8;await Vue.nextTick();finish({records:[manualChoice]});await pending
 assert.deepEqual(s.manualChoices.value,[]);assert.equal(s.manualName.value,'合成维修门店');assert.equal(s.manualSearched.value,false)
})
test('a parking change during location confirmation prevents adding the old result to the new context',async t=>{
 let finish;const f=nameSearchSetup(t,async path=>path.endsWith('/places')?{records:[manualChoice]}:new Promise(resolve=>{finish=resolve})),s=f.context
 s.manualName.value='合成维修门店';await Vue.nextTick();await s.findManual();const pending=s.chooseManual(s.manualChoices.value[0]);f.props.locationToken='new-parking';await Vue.nextTick();finish({});await pending
 assert.equal(f.calls.some(c=>c.path.endsWith('/manual')),false);assert.deepEqual(s.manualAdded.value,[])
})
test('an uncertain candidate add retries the same idempotent operation and keeps invalid locations blocked',async t=>{
 let fail=true;const f=nameSearchSetup(t,async path=>{if(path.endsWith('/places'))return {records:[manualChoice,{...manualChoice,token:'bad',candidate:{...manualChoice.candidate,mock:true}}]};if(path.endsWith('/manual')){if(fail)throw Error('synthetic uncertain response');return manualResult()}return {}}),s=f.context
 s.manualName.value='合成维修门店';await Vue.nextTick();await s.findManual();await s.chooseManual(s.manualChoices.value[1]);assert.equal(f.calls.length,1)
 await s.chooseManual(s.manualChoices.value[0]);assert.equal(s.manualAdded.value.length,0);fail=false;await s.chooseManual(s.manualChoices.value[0])
 const attempts=f.calls.filter(c=>c.path.endsWith('/manual'));assert.equal(attempts.length,2);assert.equal(attempts[0].config.headers['Idempotency-Key'],attempts[1].config.headers['Idempotency-Key']);assert.equal(s.manualAdded.value.length,1)
})
