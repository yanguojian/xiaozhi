/** 截取公开聊天行中的正文，过滤平台通知。发送者名称不会提交给提词模型。 */
export function commentBody(line) {
    const normalized = line.replace(/\s+/g, ' ').trim();
    const row = normalized.replace(/^(?:【[^】]+】\s*)+/, '');
    const match = row.match(/^([^:：]{1,70})[:：]\s*(.{1,180})$/u);
    if (!match || /^(?:系统消息|官方通知|房管公告|平台公告)$/u.test(match[1].trim())) return null;
    return match[2].trim() || null;
}
