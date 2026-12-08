const test = require('node:test');
const assert = require('node:assert/strict');
const { repairHistoryForDisplay } = require('../utils/repair-history');

test('only reviewed versions and the pending submission appear in application history', () => {
  const versions = ['09:00','09:05','09:10','09:20'].map(submitted_at => ({ submitted_at, description: submitted_at }));
  const order = { versions, current_status:'PENDING_REVIEW', audits:[{result:'RETURNED', created_at:'09:06'}] };
  const { rounds } = repairHistoryForDisplay(order);
  const submissions = rounds[0].sections['申请记录'].map(e => e.fields.find(f => f.label === '提交时间').value);
  assert.deepEqual(submissions, ['09:05','09:20']);
});

test('calls follow receipt time even when registered later or before rework approval', () => {
  const order = {
    reworkRequests:[
      {request_status:'WITHDRAWN',created_at:'09:10'},
      {request_status:'REJECTED',created_at:'10:00',reviewed_at:'10:02'},
      {request_status:'APPROVED',created_at:'10:05',reviewed_at:'10:08'},
      {request_status:'PENDING',created_at:'12:00'}
    ],
    emergencyCalls:['09:00','10:00','10:07','12:01'].map(received_at => ({received_at,recorded_at:'13:00'}))
  };
  const { rounds } = repairHistoryForDisplay(order);
  assert.deepEqual(rounds.map(r => r.sections['紧急来电'].map(e=>e.fields[0].value)),[['09:00'],['10:00','10:07'],['12:01']]);
  assert.deepEqual(rounds.map(r => r.sections['申请记录'].length),[0,2,1]);
});

test('call entries retain their identifier for the edit action across API field naming styles', () => {
  const { rounds } = repairHistoryForDisplay({
    emergencyCalls:[
      {call_id:17,received_at:'09:00'},
      {callId:18,received_at:'09:01'}
    ]
  });
  assert.deepEqual(rounds[0].sections['紧急来电'].map(entry => entry.callId), [17,18]);
});

test('dispatch response time follows the invitation and identifies the actual response', () => {
  for (const [status,label] of Object.entries({ACCEPTED:'接单时间',REWORKED:'接单时间',HANDED_OVER:'接单时间',REJECTED:'拒单时间',TIMEOUT:'',PENDING:''})) {
    const dispatch = {dispatch_status:status,created_at:'10:00',decided_at:status==='PENDING'?null:'10:02',accept_deadline:'11:00'};
    const {sections} = repairHistoryForDisplay({dispatches:[dispatch]}).rounds[0];
    const fields = sections['派单记录'][0].fields.map(f=>f.label);
    assert.equal(fields[fields.indexOf('派单时间')+1],label || '办理状态');
    assert.ok(!fields.includes('接单截止') && !fields.includes('处理时间'));
    const outcome = sections['派单记录'][0].fields.find(f => f.label === '办理状态').value;
    if (status === 'REWORKED') assert.equal(outcome, '已接单');
    if (status === 'TIMEOUT') {
      assert.equal(outcome, '超时未处理');
      assert.ok(!fields.includes('超时记录时间') && !fields.includes('接单时间'));
    }
    assert.equal(Object.keys(sections)[Object.keys(sections).indexOf('维修结果')+1],'紧急来电');
  }
});
