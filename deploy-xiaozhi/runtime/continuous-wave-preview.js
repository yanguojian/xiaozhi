const motionAvatar = 'xiaozhi_pastel_motion_v1';
const continuousWave = [{
    audiotype: 4,
    imgpath: '/srv/xiaozhi/assets/motion/greeting/frames',
    audiopath: '/srv/xiaozhi/assets/motion/greeting/action.wav',
}];

async function playContinuousWave() {
    if (!sessionid || pc?.connectionState !== 'connected') return showError('先点开始连接，等画面出现');
    const button = document.getElementById('btnContinuousWave');
    const session = String(sessionid);
    button.disabled = true;
    let accepted = false;
    try {
        await document.getElementById('audio').play().catch(() => {});
        const post = async (path, payload) => {
            const response = await fetch(path, {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ ...payload, sessionid: session }),
            });
            const result = await response.json();
            if (!response.ok || result.code !== 0) throw new Error(result.msg || '动作暂时不可用');
            return result;
        };
        const state = await post('/is_speaking', {});
        if (state.data) return showError('等这句话说完再挥手');
        if (session !== String(sessionid)) return;
        await post('/set_audiotype', { audiotype: continuousWave[0].audiotype });
        accepted = true;
    } catch (error) {
        showError(error.message || String(error));
    } finally {
        if (accepted) setTimeout(() => { button.disabled = false; }, 5300);
        else button.disabled = false;
    }
}
