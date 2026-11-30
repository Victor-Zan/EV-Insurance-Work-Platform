import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript} from '@vue/compiler-sfc'
import {compile} from '@vue/compiler-dom'
import ts from 'typescript'
import * as Vue from 'vue'
const {descriptor}=parse(readFileSync(new URL('../src/features/funds/FundsAssessment.vue',import.meta.url),'utf8'))
function priceText(f){
 const {code}=compile(descriptor.template.content,{mode:'function',prefixIdentifiers:true}),render=new Function('Vue',code)(Vue),texts=[]
 function visit(v){if(!v||typeof v!=='object')return;if(typeof v.children==='string')texts.push(v.children);if(Array.isArray(v.children))v.children.forEach(visit)}
 visit(render(Vue.proxyRefs(f.context),[]));return texts.join(' ')
}
function fixture(){
 let code=ts.transpileModule(compileScript(descriptor,{id:'funds-assessment-test'}).content,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText
 code=code.replace(/import\s*\{([^}]+)\}\s*from\s*['"]vue['"];?/g,(_,names)=>'const {'+names.replace(/\s+as\s+/g,':')+'}=__vue;').replace(/import .*from ['"].*['"];?/g,'').replace('export default','return')
 code='const httpClient=__client,ElDialog={};const URL=__urls;'+code
 let quote={confirmedAmount:'600.00',assessment:{id:'assessment-one',lossFileId:'loss-one',amount:'620.00',sourceCurrent:true},gate:{customerServiceConfirmationRecorded:true}},fileType='image/png',unmount,responder,created=0
 const calls=[],revoked=[]
 const client={async get(path){calls.push(path);if(responder)return responder(path);return path.startsWith('/quotations/')?{data:{data:quote}}:{data:{type:path.includes('/preview?')?'image/png':fileType},headers:{'x-page-count':'3'}}}}
 const component=new Function('__vue','__client','__urls',code)({...Vue,watch(){},onUnmounted(fn){unmount=fn}},client,{createObjectURL(){return 'blob:funds-'+created++},revokeObjectURL(url){revoked.push(url)}})
 const props=Vue.reactive({caseId:'synthetic-funds-assessment'})
 const context=component.setup(props,{expose(){}})
 return {context,calls,revoked,unmount:()=>unmount(),setQuote(next){quote=next},basis(value){props.financialBasis=value},pdf(){fileType='application/pdf'},respond(fn){responder=fn}}
}
test('shows the confirmed loss amount and its linked original; images and unmount release blob URLs',async()=>{
 const f=fixture();await f.context.load();assert.equal(f.context.confirmed.value,true);assert.equal(f.context.quote.value.assessment.amount,'620.00');assert.deepEqual(f.calls,['/quotations/cases/synthetic-funds-assessment','/materials/loss-one/download']);assert.equal(f.context.preview.value,f.context.original.value);f.unmount();assert.deepEqual(f.revoked,['blob:funds-0'])
})
test('PDF pages use the protected preview, retain original download and clean up prior pages',async()=>{
 const f=fixture();f.pdf();await f.context.load();assert.equal(f.context.pages.value,3);assert.notEqual(f.context.preview.value,f.context.original.value);assert.equal(f.calls.at(-1),'/materials/loss-one/preview?page=1')
 f.context.page.value=2;await f.context.load();assert.equal(f.calls.at(-1),'/materials/loss-one/preview?page=2');assert.deepEqual(f.revoked,['blob:funds-0','blob:funds-1']);f.unmount();assert.equal(f.revoked.length,4)
})
test('missing sources, unconfirmed amounts and failed downloads are explicit; older responses cannot replace newer data',async()=>{
 const f=fixture();f.setQuote({assessment:{amount:'620.00',sourceCurrent:false},gate:{customerServiceConfirmationRecorded:false}});await f.context.load();assert.equal(f.context.confirmed.value,false);assert.equal(f.context.error.value,'')
 f.respond(async()=>{throw Error('合成网络错误')});await f.context.load();assert.equal(f.context.error.value,'合成网络错误');assert.equal(f.context.preview.value,'')
 let resolve;f.respond(()=>new Promise(r=>{resolve=r}));const old=f.context.load();f.respond(async()=>({data:{data:{assessment:{lossFileId:undefined,amount:'800.00',sourceCurrent:false},gate:{customerServiceConfirmationRecorded:false}}}}));await f.context.load();resolve({data:{data:{assessment:{lossFileId:'old-file',amount:'1.00',sourceCurrent:true},gate:{customerServiceConfirmationRecorded:true}}}});await old;assert.equal(f.context.quote.value.assessment.amount,'800.00');assert.equal(f.context.preview.value,'')
})


test('confirmed manually recorded assessment is valid without an original and makes no material request',async()=>{
 const f=fixture();f.setQuote({confirmedAmount:'600.00',assessment:{id:'manual',amount:'620.00',sourceCurrent:true},gate:{customerServiceConfirmationRecorded:true}});await f.context.load()
 assert.equal(f.context.confirmed.value,true);assert.equal(f.context.error.value,'');assert.equal(f.context.preview.value,'');assert.deepEqual(f.calls,['/quotations/cases/synthetic-funds-assessment'])
})
test('funds shows the independent final price and never falls back to an assessed amount without a confirmation snapshot',async()=>{
 const f=fixture();await f.context.load();assert.equal(f.context.confirmed.value,true)
 assert.match(priceText(f),/600\.00/);assert.doesNotMatch(priceText(f),/620\.00/)
 f.setQuote({assessment:{id:'manual',amount:'620.00',sourceCurrent:true},gate:{customerServiceConfirmationRecorded:true}})
 await f.context.load();assert.equal(f.context.confirmed.value,false);assert.match(priceText(f),/未确认/)
})
test('funds shows the confirmed shop cost, signed profit, and unavailable zero-denominator rate',async()=>{
 const f=fixture(),gate={customerServiceConfirmationRecorded:true}
 const quote={confirmedAmount:'60.00',assessment:{amount:'60.00',sourceCurrent:true},gate,
  financialBasis:{shopAmount:'80.00',profitAmount:'-20.00',profitRate:'-33.33'}}
 f.setQuote(quote);await f.context.load()
 assert.match(priceText(f),/网点应付 80\.00 元 平台盈利 -20\.00 元 利润率 -33\.33%/)
 f.setQuote({...quote,confirmedAmount:'0.00',financialBasis:{...quote.financialBasis,profitAmount:'-80.00',profitRate:null}});await f.context.load()
 assert.match(priceText(f),/利润率 —/)
})

test('low assessment shows pending amounts until the effective funds agreement supplies the profit',async()=>{
 const f=fixture(),financial={rule:'ASSESSMENT_NEGOTIATED_PAY_V2',insuranceAmount:'800.00',shopAmount:null,profitAmount:null,profitRate:null}
 f.setQuote({confirmedAmount:'800.00',assessment:{sourceCurrent:true},gate:{customerServiceConfirmationRecorded:true},financialBasis:financial})
 await f.context.load();assert.match(priceText(f),/网点应付 待协商 平台盈利 待确定 利润率 —/)
 f.basis({...financial,shopAmount:'750.00',profitAmount:'50.00',profitRate:'6.25'})
 assert.match(priceText(f),/网点应付 750\.00 元 平台盈利 50\.00 元 利润率 6\.25%/)
})
