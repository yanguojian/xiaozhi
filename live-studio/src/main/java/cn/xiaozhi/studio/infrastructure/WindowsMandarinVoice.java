package cn.xiaozhi.studio.infrastructure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** 使用 Windows 本机普通话语音。输入经标准输入传递，观众文本不参与命令拼接。 */
final class WindowsMandarinVoice {
    private static final String SCRIPT = """
            $ErrorActionPreference = 'Stop'
            Add-Type -AssemblyName System.Speech
            $synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
            try {
                $synth.SelectVoice($env:XIAOZHI_SAPI_VOICE)
                $format = New-Object System.Speech.AudioFormat.SpeechAudioFormatInfo(
                    24000,
                    [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,
                    [System.Speech.AudioFormat.AudioChannel]::Mono)
                $synth.SetOutputToWaveFile($env:XIAOZHI_SAPI_OUTPUT, $format)
                $encoded = [Console]::In.ReadToEnd()
                $text = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
                # 按句式变化语速和音高，问句稍微上扬，叙述轻一点。
                # 转义弹幕和模型生成的台词，避免文本被当成 SSML 控制标签。
                $parts = foreach ($part in ($text -split '(?<=[。！？!?…])')) {
                    if ($part.Length -eq 0) { continue }
                    $pitch = '+6%'
                    $rate = '+1%'
                    if ($part -match '[？?]$') { $pitch = '+10%'; $rate = '-3%' }
                    elseif ($part -match '[！!]$') { $pitch = '+9%'; $rate = '+5%' }
                    $safe = [Security.SecurityElement]::Escape($part)
                    '<prosody rate="' + $rate + '" pitch="' + $pitch + '">' + $safe + '</prosody>'
                }
                $ssml = '<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" xml:lang="zh-CN">' +
                        ($parts -join ' ') + '</speak>'
                $synth.SpeakSsml($ssml)
                $synth.SetOutputToNull()
            } finally {
                $synth.Dispose()
            }
            """;

    byte[] wav(String voice, String text) {
        try {
            var target = Files.createTempFile("xiaozhi-sapi-", ".wav");
            Process process = null;
            try {
                String command = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
                // PowerShell 7 能枚举 Windows 现代语音，旧版 Windows PowerShell 只认桌面版语音。
                String shell = System.getenv().getOrDefault("XIAOZHI_POWERSHELL", "pwsh.exe");
                var builder = new ProcessBuilder(shell, "-NoProfile", "-NonInteractive",
                        "-EncodedCommand", command);
                builder.environment().put("XIAOZHI_SAPI_VOICE", voice);
                builder.environment().put("XIAOZHI_SAPI_OUTPUT", target.toString());
                builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                builder.redirectError(ProcessBuilder.Redirect.INHERIT);
                process = builder.start();
                try (var input = process.getOutputStream()) {
                    input.write(Base64.getEncoder().encode(text.getBytes(StandardCharsets.UTF_8)));
                }
                if (!process.waitFor(18, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IllegalStateException("Windows 普通话合成失败");
                }
                return Files.readAllBytes(target);
            } finally {
                if (process != null && process.isAlive()) process.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
                Files.deleteIfExists(target);
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Windows 普通话合成被中断", error);
        } catch (IOException error) {
            throw new IllegalStateException("无法读取 Windows 合成音频", error);
        }
    }
}
