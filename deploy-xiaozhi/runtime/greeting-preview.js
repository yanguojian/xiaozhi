async function playGreeting() {
    if (!sessionid || pc?.connectionState !== 'connected') {
        return showError('先点开始连接，等画面出现');
    }
    const button = document.getElementById('btnGreeting');
    const session = String(sessionid);
    button.disabled = true;
    try {
        await document.getElementById('audio').play().catch(() => {});
        const status = await fetch('/is_speaking', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ sessionid: session }),
        });
        const state = await status.json();
        if (!status.ok || state.code !== 0) throw new Error(state.msg || '无法读取播放状态');
        if (state.data) return showError('等这句话说完再问好');
        const response = await fetch('/greeting-v3.wav');
        if (!response.ok) throw new Error('问好音频暂时不可用');
        const audio = await response.blob();
        if (String(sessionid) !== session) return;
        const body = new FormData();
        body.append('sessionid', session);
        body.append('file', audio, 'greeting-v3.wav');
        const playback = await fetch('/humanaudio', { method: 'POST', body });
        const result = await playback.json();
        if (!playback.ok || result.code !== 0) throw new Error(result.msg || '问好没有成功播出');
    } catch (error) {
        showError(error.message || String(error));
    } finally {
        setTimeout(() => { button.disabled = false; }, 1100);
    }
}
