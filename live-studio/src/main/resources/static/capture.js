const video = document.querySelector('video');
const audio = document.querySelector('audio');
const button = document.querySelector('button');
const statusLine = document.querySelector('p');
let peer;
let heartbeat;

// 媒体由浏览器通过 WebRTC 接收，Java 只转发信令和播报指令。
async function post(path, body) {
    const response = await fetch(path, {
        method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body),
    });
    if (!response.ok) {
        const data = await response.json().catch(() => ({}));
        throw new Error(data.message || '连接请求失败');
    }
    return response;
}

function waitForIce(connection) {
    if (connection.iceGatheringState === 'complete') return Promise.resolve();
    return new Promise((resolve, reject) => {
        const timeout = setTimeout(() => {
            connection.removeEventListener('icegatheringstatechange', listener);
            reject(new Error('等待媒体中继超时'));
        }, 10000);
        function listener() {
            if (connection.iceGatheringState !== 'complete') return;
            clearTimeout(timeout);
            connection.removeEventListener('icegatheringstatechange', listener);
            resolve();
        }
        connection.addEventListener('icegatheringstatechange', listener);
    });
}

function showFailure(message) {
    clearInterval(heartbeat);
    heartbeat = undefined;
    if (peer) {
        peer.onconnectionstatechange = null;
        peer.close();
    }
    button.hidden = false;
    button.disabled = false;
    statusLine.textContent = message;
}

button.onclick = async () => {
    button.disabled = true;
    statusLine.textContent = '正在连接媒体中继';
    try {
        const config = await fetch('/api/preview/config', {cache: 'no-store'});
        if (!config.ok) throw new Error('预览中继不可用');
        peer = new RTCPeerConnection(await config.json());
        peer.addTransceiver('video', {direction: 'recvonly'});
        peer.addTransceiver('audio', {direction: 'recvonly'});
        peer.createDataChannel('chat');
        peer.ontrack = ({track}) => {
            const player = track.kind === 'video' ? video : audio;
            player.srcObject = new MediaStream([track]);
            player.play().catch(() => {
                if (player === audio) statusLine.textContent = '点一下画面启用声音';
            });
        };
        await peer.setLocalDescription(await peer.createOffer());
        await waitForIce(peer);
        const answer = await (await post('/api/preview/offer', {sdp: peer.localDescription.sdp})).json();
        const session = String(answer.sessionid ?? '');
        if (!session) throw new Error('预览没有返回会话');
        async function renew() {
            try { await post('/api/preview/heartbeat', {session}); }
            catch (error) { showFailure(error.message); }
        }
        peer.onconnectionstatechange = () => {
            if (peer.connectionState === 'connected') {
                button.hidden = true;
                statusLine.textContent = audio.paused ? '点一下画面启用声音' : '';
                if (!heartbeat) {
                    heartbeat = setInterval(renew, 4000);
                    renew();
                }
            }
            if (['disconnected', 'failed', 'closed'].includes(peer.connectionState))
                showFailure('预览已断开，请重新连接');
        };
        await peer.setRemoteDescription({type: answer.type, sdp: answer.sdp});
    } catch (error) { showFailure(error.message); }
};
video.onclick = () => audio.play().then(() => { statusLine.textContent = ''; }).catch(() => {});
window.addEventListener('pagehide', () => { if (peer) peer.close(); });
