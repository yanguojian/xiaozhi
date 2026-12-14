import test from 'node:test';
import assert from 'node:assert/strict';
import {commentBody} from './message.mjs';
test('提取主播和观众弹幕正文', () => {
    assert.equal(commentBody('【主播】\n 演示主播:小栀测试'), '小栀测试');
    assert.equal(commentBody('观众：结局是什么？'), '结局是什么？');
});
test('过滤系统通知和无正文的行', () => {
    assert.equal(commentBody('系统消息:某人送出礼物'), null);
    assert.equal(commentBody('欢迎来到直播间'), null);
    assert.equal(commentBody('某位观众：  '), null);
});
