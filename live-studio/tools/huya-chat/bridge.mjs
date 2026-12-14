import {chromium} from 'playwright-core';
import {createHash, randomUUID} from 'node:crypto';
import {setTimeout as wait} from 'node:timers/promises';
import {commentBody} from './message.mjs';

const room = process.argv[2] || process.env.XIAOZHI_HUYA_ROOM || '';
if (!/^\d{1,12}$/.test(room)) throw new Error('请输入有效的虎牙房间号');
const studioPort = process.env.XIAOZHI_AGENT_PORT || '18020';
const chrome = process.env.XIAOZHI_CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const studio = 'http://127.0.0.1:' + studioPort;
const browser = await chromium.launch({executablePath: chrome, headless: true});
let quitting = false;
let pending = [];
const session = randomUUID();
let lastReported;
let cursor = 0;
const page = await browser.newPage();

async function post(path, data) {
    const response = await fetch(studio + path, {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify(data),
        signal: AbortSignal.timeout(5000)
    });
    if (!response.ok) throw new Error('工作台接口 HTTP ' + response.status);
    return response.json();
}

async function report(connected) {
    await post('/api/platform/huya/heartbeat', {room, connected});
    if (lastReported !== connected) console.log('虎牙 ' + room + (connected ? ' 已连接聊天区' : ' 聊天区断开'));
    lastReported = connected;
}

/** 仅监听正常打开页面后新增的可见聊天行。跳过历史，不读取内部接口或视频画面。 */
async function subscribe() {
    await page.goto('https://www.huya.com/' + room, {waitUntil: 'domcontentloaded', timeout: 25000});
    await page.locator('#chat-room__list').waitFor({state: 'attached', timeout: 15000});
    if (new URL(page.url()).pathname !== '/' + room) throw new Error('网页已跳到其他直播间');
    await page.evaluate(() => {
        window.xiaozhiChat?.observer.disconnect();
        const box = document.querySelector('#chat-room__list');
        const queue = [];
        const seen = new WeakSet(box.querySelectorAll('[class^="msg--"]'));
        const observer = new MutationObserver(records => {
            for (const record of records) {
                const nodes = [...record.addedNodes];
                const target = record.target.nodeType === Node.ELEMENT_NODE ? record.target : record.target.parentElement;
                const row = target?.closest('[class^="msg--"]');
                if (row) nodes.push(row);
                for (const node of nodes) {
                    if (node.nodeType !== Node.ELEMENT_NODE) continue;
                    const messages = [...(node.matches('[class^="msg--"]') ? [node] : []),
                        ...node.querySelectorAll('[class^="msg--"]')];
                    for (const message of messages) {
                        if (seen.has(message)) continue;
                        const line = message.innerText.trim();
                        if (!line) continue;
                        seen.add(message);
                        queue.push(line);
                    }
                }
            }
            if (queue.length > 120) queue.splice(0, queue.length - 120);
        });
        observer.observe(box, {childList: true, characterData: true, subtree: true});
        window.xiaozhiChat = {box, queue, observer};
    });
}

async function read() {
    if (new URL(page.url()).pathname !== '/' + room) throw new Error('直播间页面发生跳转');
    const lines = await page.evaluate(() => {
        const state = window.xiaozhiChat;
        return state?.box.isConnected ? state.queue.splice(0) : null;
    });
    if (!lines) throw new Error('直播间聊天区已经替换');
    for (const line of lines) {
        const text = commentBody(line);
        if (!text) continue;
        const id = createHash('sha256').update(session + ':' + (++cursor)).digest('hex');
        pending.push({id, text, received: Date.now()});
    }
    pending = pending.filter(message => Date.now() - message.received < 30000).slice(-40);
}

async function flush() {
    if (pending.length) {
        const {id, text} = pending[0];
        const result = await post('/api/platform/huya/comments', {room, id, text});
        pending.shift();
        if (result.accepted) console.log('新弹幕已交给工作台');
    }
}

process.once('SIGINT', () => { quitting = true; });
process.once('SIGTERM', () => { quitting = true; });
try {
    while (!quitting) {
        try {
            await subscribe();
            await report(true);
            let lastHeartbeat = Date.now();
            while (!quitting) {
                await read();
                await flush();
                if (Date.now() - lastHeartbeat >= 4000) {
                    await report(true);
                    lastHeartbeat = Date.now();
                }
                await wait(1000);
            }
        } catch (error) {
            console.error('虎牙连接暂不可用：' + error.message);
            await report(false).catch(() => {});
            await wait(4500);
        }
    }
} finally {
    await report(false).catch(() => {});
    await browser.close();
}
