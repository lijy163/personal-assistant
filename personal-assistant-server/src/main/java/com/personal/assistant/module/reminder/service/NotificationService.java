package com.personal.assistant.module.reminder.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.personal.assistant.common.exception.BusinessException;
import com.personal.assistant.common.exception.ErrorCode;
import com.personal.assistant.module.reminder.entity.NotificationChannel;
import com.personal.assistant.module.reminder.entity.NotificationLog;
import com.personal.assistant.module.reminder.mapper.NotificationChannelMapper;
import com.personal.assistant.module.reminder.mapper.NotificationLogMapper;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class NotificationService {
    static final String SERVER_CHAN = "SERVER_CHAN";
    static final String PUSHPLUS = "PUSHPLUS";
    static final String PUSHPLUS_ENDPOINT = "https://www.pushplus.plus/send";

    private final NotificationChannelMapper channels;
    private final NotificationLogMapper logs;
    private final SecretCryptoService crypto;
    private final RestClient client;

    @org.springframework.beans.factory.annotation.Autowired
    public NotificationService(NotificationChannelMapper channels, NotificationLogMapper logs, SecretCryptoService crypto) {
        this(channels, logs, crypto, boundedClient());
    }

    private static RestClient.Builder boundedClient() {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(10000);
        return RestClient.builder().requestFactory(factory);
    }

    public NotificationService(NotificationChannelMapper channels, NotificationLogMapper logs,
                               SecretCryptoService crypto, RestClient.Builder clientBuilder) {
        this.channels = channels;
        this.logs = logs;
        this.crypto = crypto;
        this.client = clientBuilder.build();
    }

    public void send(Long userId, Long reminderId, Long channelId, String title, String content) {
        sendCategorized(userId,reminderId,channelId,title,content,
                title != null && title.startsWith("深圳天气早报") ? "WEATHER" : "NOTICE");
    }

    public void sendCategorized(Long userId, Long reminderId, Long channelId, String title, String content, String category) {
        NotificationChannel channel = channels.selectById(channelId);
        if (channel == null || !userId.equals(channel.getUserId()) || !Boolean.TRUE.equals(channel.getEnabled())) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, "通知通道不可用");
        }
        boolean success = false;
        String message = "发送成功";
        try {
            String target = crypto.decrypt(channel.getWebhookEncrypted());
            if (SERVER_CHAN.equals(channel.getChannelType()) || ReminderService.isServerChanWebhook(target)) {
                sendServerChan(target, title, content);
            } else if (PUSHPLUS.equals(channel.getChannelType()) || ReminderService.isPushPlusToken(target)) {
                sendPushPlus(target, title, content);
            } else {
                sendWebhook(target, title, content);
            }
            success = true;
        } catch (Exception exception) {
            message = safeMessage(exception);
            if (exception instanceof Rejected rejected) throw rejected;
            throw new BusinessException(ErrorCode.INTEGRATION_ERROR, "通知发送失败：" + message);
        } finally {
            NotificationLog log = new NotificationLog();
            log.setUserId(userId);
            log.setTitle(title);
            log.setContent(content);
            log.setCategory(category);
            log.setReminderId(reminderId);
            log.setChannelId(channelId);
            log.setSuccess(success);
            log.setMessage(message);
            log.setCreatedAt(LocalDateTime.now());
            logs.insert(log);
        }
    }

    private void sendServerChan(String url, String title, String content) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("title", title);
        form.add("desp", content == null || content.isBlank() ? title : content);
        if (!ReminderService.isServerChanWebhook(url)) throw new Rejected("方糖地址无效");
        for (int attempt = 0; ; attempt++) {
            try {
                JsonNode reply = client.post().uri(url).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form).retrieve().body(JsonNode.class);
                if (reply == null || !reply.path("code").asText().matches("-?[0-9]+"))
                    throw new IllegalStateException("invalid response");
                if (!"0".equals(reply.path("code").asText()))
                    throw new Rejected("方糖拒绝请求，错误码 " + reply.path("code").asText());
                JsonNode errno = reply.path("data").path("errno");
                if (!errno.isMissingNode() && !"0".equals(errno.asText()))
                    throw new Rejected("方糖返回发送错误");
                return;
            } catch (org.springframework.web.client.HttpClientErrorException.TooManyRequests e) {
                if (attempt > 0) throw new Rejected("方糖限流");
                pause();
            } catch (org.springframework.web.client.ResourceAccessException e) {
                if (!(e.getMostSpecificCause() instanceof java.net.ConnectException
                        || e.getMostSpecificCause() instanceof java.net.UnknownHostException)) throw e;
                if (attempt > 0) throw new Rejected("无法连接方糖");
                pause();
            }
        }
    }

    private void pause() {
        try { Thread.sleep(1500); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Rejected("通知重试已中止");
        }
    }

    public static final class Rejected extends BusinessException {
        private Rejected(String reason) { super(ErrorCode.INTEGRATION_ERROR, reason); }
    }

    /**
     * PushPlus 用 JSON 提交，token 直接放在 body 里；template 固定 txt，
     * 这样摘要里的换行和【】分组标记不会被当成 HTML 转义掉。
     */
    private void sendPushPlus(String token, String title, String content) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("token", token.trim());
        form.put("title", title);
        form.put("content", content == null || content.isBlank() ? title : content);
        form.put("template", "markdown");
        JsonNode response = client.post().uri(PUSHPLUS_ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON).body(form)
                .retrieve().body(JsonNode.class);
        if (response == null || response.path("code").asInt(-1) != 200) {
            throw new Rejected("PushPlus 返回失败");
        }
    }

    /**
     * 通用 Webhook 按目标站点自动切换报文格式。
     *
     * <p>企业微信、钉钉、飞书的群机器人都只接受自己的固定结构，收到 {title,text}
     * 会直接返回参数错误——这正是「通道配好了却收不到消息」最常见的原因。
     * 机器人文本消息没有独立标题字段，所以标题合并进正文首行。</p>
     */
    private void sendWebhook(String url, String title, String content) {
        String text = stripMarkdown(content == null || content.isBlank() ? title : content);
        String host = hostOf(url);
        Object body;
        if (host.contains("qyapi.weixin.qq.com") || host.contains("oapi.dingtalk.com")) {
            body = Map.of("msgtype", "text", "text", Map.of("content", withTitle(title, text)));
        } else if (host.contains("open.feishu.cn") || host.contains("open.larksuite.com")) {
            body = Map.of("msg_type", "text", "content", Map.of("text", withTitle(title, text)));
        } else {
            body = Map.of("title", title, "text", text);
        }
        client.post().uri(url).contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().toBodilessEntity();
    }

    /**
     * 群机器人的 text 消息是纯文本，Markdown 标记会原样显示成星号和井号，
     * 这里去掉标题层级和加粗，保留换行与编号。
     */
    private String stripMarkdown(String text) {
        return text.replaceAll("(?m)^#{1,6}\\s*", "").replace("**", "");
    }

    private String withTitle(String title, String text) {
        String merged = title == null || title.isBlank() ? text : title + "\n" + text;
        // 企业微信文本消息上限 2048 字节，中文按 3 字节估算，保守截到 600 字。
        return merged.length() <= 600 ? merged : merged.substring(0, 597) + "...";
    }

    private String hostOf(String url) {
        try {
            String host = java.net.URI.create(url).getHost();
            return host == null ? "" : host.toLowerCase();
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    private String safeMessage(Exception exception) {
        if (exception instanceof Rejected) return exception.getMessage();
        if (exception instanceof org.springframework.web.client.RestClientResponseException http)
            return "通知服务 HTTP " + http.getStatusCode().value();
        return "通知结果未确认（" + exception.getClass().getSimpleName() + "）";
    }
}
