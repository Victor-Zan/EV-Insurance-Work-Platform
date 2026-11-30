<script setup lang="ts">
import {label,localTime} from '@/shared/ui/presentation'
import {computed,onMounted,ref,watch} from 'vue'
import {ElDialog} from 'element-plus'
import FundsAssessment from './FundsAssessment.vue'
import {chinaBusinessTime,fundsDirection,fundsConfirmationIssue,fundsAmount,fundsFailureMessage} from './funds-flow'
import {currentUser,httpClient} from '@/shared/http/client'
import FundsImportPanel from './FundsImportPanel.vue'
import type {QuoteCase} from '../quotation/quotation'
interface Direction {target:string|null;net:string;status:string}
interface Funds {stagedFlow:boolean;flowStage:string;receiveConfirmed:boolean;payConfirmed:boolean;canConfirmReceive:boolean;canConfirmPay:boolean;canRecordReceive:boolean;canRecordPay:boolean;canSetPayTarget:boolean;caseId:string;version:number;currency:string;receivable?:Direction;payable:Direction;financialBasis?:QuoteCase['financialBasis']}
interface Target {id:number;direction:string;amount:string|null;reason:string;createdAt:string;actorId:number}
interface Entry {id:string;direction:string;amount:string;occurredAt:string;reversed:boolean;transactionNo?:string;note?:string}
const emit=defineEmits<{changed:[]}>()
const props=defineProps<{caseId:string;readonly?:boolean;refreshToken?:number}>(),base=`/funds/cases/${props.caseId}`
const data=ref<Funds>(),entries=ref<Entry[]>([]),total=ref(0),page=ref(1),busy=ref(false),message=ref(''),amount=ref(''),number=ref(''),time=ref(chinaBusinessTime()),note=ref(''),pending=ref<{body:string;key:string}>()
const noteOpen=ref(false)
const confirmedAmount=ref<string|null>(null)
const negotiatedAmount=ref(''),negotiationReason=ref(''),negotiationSource=ref('')
const negotiatedPay=computed(()=>data.value?.financialBasis?.rule==='ASSESSMENT_NEGOTIATED_PAY_V2')
const targets=ref<Target[]>([]),targetPage=ref(1),targetTotal=ref(0),reversal=ref<Entry>(),reversalReason=ref('')
const confirmationError=ref(''),messageError=ref(false),amountInput=ref<HTMLInputElement>(),numberInput=ref<HTMLInputElement>()
const direction=computed(()=>fundsDirection(data.value))
const balance=computed(()=>direction.value==='PAY'?data.value?.payable:data.value?.receivable)
const entrySettled=computed(()=>confirmedAmount.value!==null&&balance.value?.net===confirmedAmount.value)
const stepName=computed(()=>direction.value==='PAY'?'平台 → 维修网点':'保险公司 → 平台')
const amountName=computed(()=>direction.value==='PAY'?'结算金额':'到账金额')
const staff=computed(()=>currentUser.value?.roles.some(role=>role==='ADMIN'||role==='CUSTOMER_SERVICE'))
async function loadTargets(){if(!staff.value)return;const result=(await httpClient.get<{data:{records:Target[];total:number}}>(`${base}/targets`,{params:{page:targetPage.value,size:20}})).data.data;targets.value=result.records;targetTotal.value=result.total}
const cs=computed(()=>!props.readonly&&currentUser.value?.roles.some(role=>role==='ADMIN'||role==='CUSTOMER_SERVICE'))
async function load(){
 const previous=data.value?.flowStage
 data.value=(await httpClient.get<{data:Funds}>(base)).data.data
 if(previous!==data.value.flowStage){time.value=chinaBusinessTime();noteOpen.value=false;if(previous!==undefined){amount.value='';number.value='';note.value=''}}
 confirmedAmount.value=null
 if(cs.value&&direction.value){
  const quote=(await httpClient.get<{data:QuoteCase}>(`/quotations/cases/${props.caseId}`)).data.data
  if(quote.gate.customerServiceConfirmationRecorded&&quote.assessment?.sourceCurrent){
   const financial=data.value.financialBasis??quote.financialBasis
   const target=financial?(direction.value==='PAY'?financial.shopAmount:financial.insuranceAmount):quote.confirmedAmount
   if(target!=null)confirmedAmount.value=fundsAmount(target)
  }
 }
 const source=negotiatedPay.value?JSON.stringify([data.value.financialBasis?.basisVersion,data.value.payable.target]):''
 if(source!==negotiationSource.value){negotiatedAmount.value=data.value.payable.target??'';negotiationReason.value='';negotiationSource.value=source}
 const result=(await httpClient.get<{data:{records:Entry[];total:number}}>(`${base}/entries`,{params:{page:page.value,size:20}})).data.data
 entries.value=result.records;total.value=result.total;await loadTargets()
}
async function saveNegotiatedTarget(){
 if(!data.value||!negotiatedPay.value||direction.value!=='PAY')return
 const version=data.value.version,source=negotiationSource.value
 const agreed=fundsAmount(negotiatedAmount.value),reason=negotiationReason.value.trim()
 if(!reason){confirmationError.value='请填写协商说明';return}
 await load()
 if(data.value.version!==version||negotiationSource.value!==source||direction.value!=='PAY'){
  confirmationError.value='资金或核损依据已有更新，请核对后重新确认协商应付';return
 }
 const financial=data.value.financialBasis
 if(!negotiatedPay.value||!financial||!data.value.canSetPayTarget){confirmationError.value='当前尚不能确认协商应付，请刷新并核对资金步骤';return}
 const cents=BigInt(agreed.replace('.',''))
 if(cents>BigInt(fundsAmount(financial.insuranceAmount).replace('.',''))){confirmationError.value='协商应付不能超过最终核损金额';return}
 if(cents<BigInt(fundsAmount(data.value.payable.net).replace('.',''))){confirmationError.value='协商应付不能低于累计有效结算金额';return}
 await post<Funds>(`${base}/targets`,{expectedVersion:version,direction:'PAY',amount:agreed,reason,quotationBasisVersion:financial.basisVersion})
 negotiationReason.value='';message.value='协商应付已保存'
}
async function run(action:()=>Promise<void>){if(busy.value)return;busy.value=true;message.value='';confirmationError.value='';messageError.value=false;try{await action()}catch(error){messageError.value=true;message.value=fundsFailureMessage(error);if(error&&typeof error==='object'&&'code' in error&&error.code==='FUNDS_VERSION_CONFLICT'){try{await load();emit('changed')}catch{message.value+='；状态刷新失败，请点击刷新后重试。'}}}finally{busy.value=false}}
async function post<T=unknown>(path:string,body:unknown){const serialized=JSON.stringify({path,body});if(pending.value?.body!==serialized)pending.value={body:serialized,key:crypto.randomUUID()};const response=await httpClient.post<{data:T}>(path,body,{headers:{'Idempotency-Key':pending.value.key}});pending.value=undefined;confirmationError.value='';message.value='记录已保存，历史保留';await load();emit('changed');return response.data.data}
async function confirmStep(){
 if(!data.value||!direction.value)return
 const version=data.value.version,stage=data.value.flowStage,intended=direction.value;confirmationError.value=''
 try{
  await load()
  if(data.value.version!==version||data.value.flowStage!==stage||direction.value!==intended){confirmationError.value='资金记录已有更新，请核对当前金额和步骤后再次确认。';emit('changed');return}
  const issue=fundsConfirmationIssue(data.value)
  if(issue){confirmationError.value=issue.message;if(issue.field==='number')amountInput.value?.focus();return}
  await post(`${base}/confirmations`,{expectedVersion:version,direction:intended})
 }catch(error){confirmationError.value=error instanceof Error?error.message:'确认失败，请重试';throw error}
}
async function entry(){if(data.value&&direction.value){if(!time.value)time.value=chinaBusinessTime();const result=await post<{funds:Funds}>(`${base}/entries`,{expectedVersion:data.value.version,direction:direction.value,transactionNo:number.value.trim(),amount:fundsAmount(amount.value,true),occurredAt:new Date(time.value+'+08:00').toISOString(),note:note.value});return result.funds}}
async function confirmEntry(){
 if(!data.value||!direction.value)return
 const version=data.value.version,stage=data.value.flowStage,intended=direction.value,source=confirmedAmount.value
 await load()
 if(data.value.version!==version||data.value.flowStage!==stage||direction.value!==intended||source!==confirmedAmount.value){confirmationError.value='资金记录或最终确认金额已有更新，请核对当前金额和步骤后再次确认。';emit('changed');return}
 const expectedTarget=confirmedAmount.value
 if(expectedTarget==null){confirmationError.value=negotiatedPay.value&&intended==='PAY'?'请先填写并确认协商后的网点应付。':'缺少有效的最终确认金额，请先核对核损及客服确认。';return}
 if(intended==='PAY'&&data.value.stagedFlow&&!data.value.receiveConfirmed){confirmationError.value='请先完成保险公司到账确认，再办理网点结算。';return}
 if(intended==='PAY'&&!data.value.canSetPayTarget){confirmationError.value='当前维修网点或派单已变化，请刷新并核对后结算。';return}
 if(BigInt(fundsAmount(balance.value!.net).replace('.',''))>BigInt(fundsAmount(expectedTarget).replace('.',''))){confirmationError.value=`已记录${intended==='PAY'?'结算':'到账'}金额超过当前目标，请先核对或冲销历史流水。`;return}
 const settled=fundsAmount(balance.value!.net)===fundsAmount(expectedTarget)
 if(!settled){
  const actual=fundsAmount(amount.value,true)
  if(!number.value.trim()){confirmationError.value='请填写流水号 / 凭证编号';numberInput.value?.focus();return}
  if(BigInt(actual.replace('.',''))+BigInt(fundsAmount(balance.value!.net).replace('.',''))>BigInt(fundsAmount(expectedTarget).replace('.',''))){confirmationError.value='本次金额加已记录金额不能超过目标金额';amountInput.value?.focus();return}
 }
 if(balance.value?.target==null||fundsAmount(balance.value.target)!==expectedTarget){
  const saved=await post<Funds>(`${base}/targets`,{expectedVersion:data.value.version,direction:intended,amount:expectedTarget,reason:`确认${intended==='PAY'?'结算':'到账'}时沿用已确认的资金依据`})
  if(data.value.version!==saved.version||data.value.flowStage!==saved.flowStage||direction.value!==intended||confirmedAmount.value!==expectedTarget||balance.value?.target==null||fundsAmount(balance.value.target)!==expectedTarget){confirmationError.value='资金记录或最终确认金额已有更新，请核对后再次确认。';return}
 }
 if(settled){if(data.value.stagedFlow)await confirmStep();else message.value='当前流水已结清';return}
 const recorded=await entry()
 amount.value='';number.value='';note.value='';noteOpen.value=false
 if(!recorded||data.value.version!==recorded.version||data.value.flowStage!==recorded.flowStage||(data.value.stagedFlow&&direction.value!==intended)){confirmationError.value='本次流水已保存，资金记录另有更新，请核对后再次确认。';emit('changed');return}
 if(data.value.stagedFlow&&direction.value===intended&&balance.value?.status==='SETTLED')await confirmStep()
 else message.value=`本次${intended==='PAY'?'结算':'到账'}流水已保存，累计 ${(intended==='PAY'?recorded.payable:recorded.receivable)?.net??'0.00'} 元`
}
function openReversal(row:Entry){reversal.value=row;reversalReason.value='';message.value=''}
async function reverse(){if(!reversalReason.value.trim())throw Error('请填写冲销原因');if(data.value&&reversal.value){await post(`${base}/entries/${reversal.value.id}/reverse`,{expectedVersion:data.value.version,reason:reversalReason.value});reversal.value=undefined}}
async function download(){const response=await httpClient.get(`${base}/export`,{params:{page:page.value,size:20},responseType:'blob'});const url=URL.createObjectURL(response.data);const a=document.createElement('a');a.href=url;a.download=`ledger-${props.caseId}-${page.value}.csv`;a.click();URL.revokeObjectURL(url)}
onMounted(()=>run(load));watch(()=>props.refreshToken,()=>run(load))
</script>
<template>
 <section class="funds">
  <header class="funds-heading"><h2>{{ data?.stagedFlow?'资金流动':'资金记录' }}</h2><button :disabled="busy" @click="run(load)">刷新</button></header>
  <p v-if="message&&!(cs&&direction)" role="status">{{ message }}</p>
  <template v-if="data">
   <ol v-if="data.stagedFlow" class="fund-steps" aria-label="资金办理顺序">
    <li :class="{done:data.receiveConfirmed,current:data.flowStage==='WAITING_INSURER_PAYMENT'}"><span>01</span><div><h3>保险公司 → 平台</h3><p>{{ data.receiveConfirmed?'已确认到账':'确认实际到账' }}</p></div></li>
    <li :class="{done:data.payConfirmed,current:data.flowStage==='WAITING_SHOP_SETTLEMENT'}"><span>02</span><div><h3>平台 → 维修网点</h3><p>{{ data.payConfirmed?'已确认结算':data.receiveConfirmed?'确认网点结算':'等待到账确认' }}</p></div></li>
   </ol>
   <p v-if="data.stagedFlow&&data.flowStage==='COMPLETED'" class="completion-note" role="status">两步资金已确认，案件已完成。</p>
   <div class="funds-workspace" :class="{staff}">
    <FundsAssessment v-if="staff" :case-id="caseId" :refresh-token="refreshToken" :financial-basis="data.financialBasis"/>
    <section class="current-transfer" data-reading="当前资金步骤">
     <template v-if="cs&&direction">
      <h3>{{ stepName }}</h3>
      <div class="balance-line"><span>{{ direction==='RECEIVE'?'应收':'应付' }} <strong>{{ confirmedAmount??(negotiatedPay?'待协商':'未确认') }}</strong><template v-if="confirmedAmount!==null"> 元</template></span><span>{{ direction==='RECEIVE'?'累计到账':'累计结算' }} <strong>{{ balance?.net??'0.00' }}</strong> 元</span></div>
      <section v-if="negotiatedPay&&direction==='PAY'" class="negotiated-target" aria-label="协商网点应付">
       <p>最终核损低于核对合计，请填写与网点协商后的应付，最高 {{ data.financialBasis?.insuranceAmount }} 元。</p>
       <label>协商应付（元）<input v-model="negotiatedAmount" inputmode="decimal" :disabled="busy||!data.canSetPayTarget"/></label>
       <label>协商说明<textarea v-model="negotiationReason" maxlength="2000" rows="2" :disabled="busy||!data.canSetPayTarget"/></label>
       <button :disabled="busy||!data.canSetPayTarget" @click="run(saveNegotiatedTarget)">确认协商应付</button>
      </section>
      <label>流水号 / 凭证编号<input ref="numberInput" v-model="number" maxlength="128" :disabled="busy||entrySettled"/></label>
      <label>{{ direction==='RECEIVE'?'到账时间':'结算时间' }}（中国时间）<input v-model="time" type="datetime-local" :disabled="busy||entrySettled"/></label>
      <div class="amount-row"><label>本次{{ amountName }}（元）<input ref="amountInput" v-model="amount" inputmode="decimal" :disabled="busy||entrySettled"/></label><button class="primary" :disabled="busy" @click="run(confirmEntry)">{{ direction==='RECEIVE'?'确认到账':'确认结算' }}</button></div>
      <p v-if="confirmationError||message" class="confirmation-error" :class="{success:!confirmationError&&!messageError}" :role="confirmationError||messageError?'alert':'status'">{{ confirmationError||message }}</p>
      <details class="optional-note" :open="noteOpen" @toggle="noteOpen=($event.target as HTMLDetailsElement).open"><summary>备注（选填）</summary><textarea v-model="note" aria-label="备注（选填）" maxlength="2000" rows="2" :disabled="busy||entrySettled"/></details>
     </template>
     <template v-else><h3>资金记录</h3><p v-if="data.receivable">应收 {{ data.receivable.target??'未定' }} 元 · 已到账 {{ data.receivable.net }} 元</p><p>应付 {{ data.payable.target??'未定' }} 元 · 已结算 {{ data.payable.net }} 元</p></template>
    </section>
   </div>
  </template>
  <details><summary>资金记录与修订历史</summary>
   <section v-if="staff"><h3>应收 / 应付金额版本（{{ targetTotal }} 条）</h3><article v-for="row in targets" :key="row.id"><p>#{{ row.id }} · {{ label(row.direction) }} · {{ row.amount??'未定' }}元 · {{ localTime(row.createdAt) }} · 操作者 {{ row.actorId }}</p><p>{{ row.reason }}</p></article><button :disabled="busy||targetPage<=1" @click="targetPage--;run(loadTargets)">上一页金额版本</button><span>第 {{ targetPage }} 页</span><button :disabled="busy||targetPage*20>=targetTotal" @click="targetPage++;run(loadTargets)">下一页金额版本</button></section>
   <h3>分笔历史（{{ total }} 条）</h3><article v-for="row in entries" :key="row.id"><p>{{ label(row.direction) }} {{ row.amount }}元 · {{ localTime(row.occurredAt) }} · {{ row.reversed?'已冲销':'有效' }}</p><p v-if="row.transactionNo">凭证编号：{{ row.transactionNo }}</p><p v-if="row.note">{{ row.note }}</p><button v-if="cs&&!row.reversed" :disabled="busy" @click="openReversal(row)">整笔冲销</button></article><button :disabled="busy||page<=1" @click="page--;run(load)">上一页</button><button :disabled="busy||page*20>=total" @click="page++;run(load)">下一页</button><button :disabled="busy" @click="run(download)">导出当前页</button>
  </details>
  <ElDialog :model-value="Boolean(reversal)&&!readonly" title="冲销记录" width="min(520px,94vw)" @update:model-value="!$event&&(reversal=undefined)"><p>{{ reversal?.amount }} 元 · {{ localTime(reversal?.occurredAt??'') }}</p><label>冲销原因<textarea v-model="reversalReason" maxlength="2000" rows="3"/></label><p v-if="message" role="alert">{{ message }}</p><template #footer><button :disabled="busy" @click="reversal=undefined">取消</button><button :disabled="busy" @click="run(reverse)">确认整笔冲销</button></template></ElDialog>
  <FundsImportPanel v-if="cs&&!data?.stagedFlow" @changed="run(async()=>{await load();emit('changed')})"/>
 </section>
</template>
<style scoped>.funds{color:#20383c}.funds-heading{display:flex;align-items:center;justify-content:space-between;gap:16px}.funds-heading h2{margin:0}.funds-workspace.staff{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:24px;align-items:start}.current-transfer{min-width:0;border-left:1px solid #dce5e4;padding-left:24px}.current-transfer h3{font-size:16px;margin:0 0 12px}.balance-line{display:grid;gap:8px;padding:16px 0;border-block:1px solid #dce5e4;margin:16px 0;font-size:13px;color:#536b70}.balance-line strong{font-variant-numeric:tabular-nums;color:#20383c}.amount-row{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:12px;align-items:end;margin:16px 0}.amount-row label{margin:0!important}.amount-row button{margin:0;min-height:42px;white-space:nowrap;font-size:12px;padding:10px 12px}.amount-row input{width:100%}.amount-row .primary{background:#40675c;color:#fff;border-color:#40675c}.optional-note{margin-top:18px}.optional-note summary{color:#536b70;font-size:13px}.optional-note textarea{margin-top:12px}.confirmation-error.success{color:#43675d}.current-transfer label{display:grid;gap:8px;font-size:13px}.current-transfer input,.current-transfer textarea{border:1px solid #b5c8c5;border-radius:6px;padding:10px;font:inherit;color:#20383c;min-width:0}.funds-workspace:not(.staff) .current-transfer{border:0;padding-left:0}@media(max-width:1100px){.funds-workspace.staff{grid-template-columns:1fr}.current-transfer{border-left:0;border-top:1px solid #dce5e4;padding:20px 0 0}}.fund-steps{display:grid;grid-template-columns:1fr 1fr;gap:20px;padding:0;list-style:none;margin:24px 0}.fund-steps li{display:flex;gap:14px;padding:16px 0;border-top:3px solid #dce5e4;color:#637579}.fund-steps li>span{font-size:20px;font-variant-numeric:tabular-nums}.fund-steps h3{font-size:15px;margin:0 0 8px}.fund-steps p{font-size:12px;margin:0}.fund-steps .current{border-color:#32b77d;color:#176346}.fund-steps .done{border-color:#638d80;color:#236b4b}.confirmation-error{margin:10px 0;color:#a7313c;font-size:12px;line-height:1.6}.completion-note{color:#236b4b}details{margin-top:28px}summary{cursor:pointer;font-size:14px}@media(max-width:600px){.fund-steps{grid-template-columns:1fr}}label{display:block;margin:10px 0}input,textarea,select{width:100%;box-sizing:border-box}button{margin:6px}</style>
