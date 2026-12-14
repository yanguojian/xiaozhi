const waveAvatar = 'xiaozhi_pastel_v1';
const waveAction = [{
    audiotype: 2,
    imgpath: '/srv/xiaozhi/assets/wave/frames-v2',
    audiopath: '/srv/xiaozhi/assets/wave/silence-v2.wav',
}];

async function waveRequest(path, payload) {
    const multipart = payload instanceof FormData;
    const response = await fetch(path, {
        method: 'POST',
        headers: multipart ? undefined : { 'Content-Type': 'application/json' },
        body: multipart ? payload : JSON.stringify(payload),
    });
    const result = await response.json();
    if (!response.ok || result.code !== 0) {
        throw new Error(result.msg || '挥手动作暂时不可用');
    }
    return result;
}

async function waveGreeting() {
    if (!sessionid || pc?.connectionState !== 'connected') return showError('先点开始连接，等画面出现');
    const selectedAvatar = document.getElementById('offerAvatar').value.trim() || waveAvatar;
    if (selectedAvatar !== waveAvatar) return showError('请切回小栀的新形象后重新连接');

    const button = document.getElementById('btnWaveGreeting');
    const session = String(sessionid);
    button.disabled = true;
    try {
        await document.getElementById('audio').play().catch(() => {});
        const greeting = await fetch('/wave-greeting.wav');
        if (!greeting.ok) throw new Error('欢迎语音频暂时不可用');
        const audio = await greeting.blob();
        if (String(sessionid) !== session) return;
        const status = await waveRequest('/is_speaking', { sessionid: session });
        if (status.data) return showError('等这句话说完，再挥手打招呼');
        await waveRequest('/set_audiotype', { sessionid: session, audiotype: waveAction[0].audiotype });
        const body = new FormData();
        body.append('sessionid', session);
        body.append('file', audio, 'wave-greeting.wav');
        await waveRequest('/humanaudio', body);
    } catch (error) {
        showError(error.message || String(error));
    } finally {
        setTimeout(() => { button.disabled = false; }, 4000);
    }
}
