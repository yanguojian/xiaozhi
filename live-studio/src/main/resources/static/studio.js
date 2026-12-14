const statusLine = document.getElementById('status');
const notice = document.getElementById('notice');
const start = document.getElementById('start');
const stop = document.getElementById('stop');
const historyList = document.getElementById('history');

async function request(path, options) {
    const response = await fetch(path, options);
    const result = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(result.message || '请求失败，请检查本地服务');
    return result;
}

function display(state) {
    statusLine.textContent = (state.connected ? '采集已连接' : '采集未连接')
        + ' ｜ ' + state.status + ' ｜ 待回复 ' + state.queue;
    start.disabled = !state.connected || state.running;
    stop.disabled = !state.running;
    historyList.replaceChildren(...state.history.map(entry => {
        const item = document.createElement('li');
        item.textContent = entry.kind + ' · ' + entry.text;
        return item;
    }));
}

async function refresh() {
    try {
        const [agent, huya] = await Promise.all([request('/api/agent'), request('/api/platform/huya')]);
        display(agent);
        document.getElementById('huya').textContent = '虎牙 ' + huya.room
            + (huya.connected ? ' ｜ 网页弹幕已连接' : ' ｜ 网页弹幕未连接')
            + ' ｜ 已收录 ' + huya.accepted + ' 条';
    }
    catch (error) { statusLine.textContent = error.message; }
    finally { setTimeout(refresh, 1200); }
}

async function command(name) {
    try {
        display(await request('/api/agent/' + name, {method: 'POST'}));
        notice.textContent = '';
    } catch (error) { notice.textContent = error.message; }
}

start.onclick = () => command('start');
stop.onclick = () => command('stop');
document.getElementById('comment').onsubmit = async event => {
    event.preventDefault();
    const message = document.getElementById('message');
    try {
        const result = await request('/api/comments', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({id: crypto.randomUUID(), text: message.value}),
        });
        notice.textContent = result.accepted ? '弹幕已排队' : '弹幕重复、过快或队列已满';
        if (result.accepted) message.value = '';
    } catch (error) { notice.textContent = error.message; }
};
refresh();
