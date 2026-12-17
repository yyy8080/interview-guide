package interview.guide.modules.mail.service;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** 只接受企业微信群机器人的官方端点，绝不将 Webhook 或原始响应带入日志、异常。 */
@Component
public class WeComBotClient {

  private static final String ENDPOINT = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=";
  private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,128}");
  private final ObjectMapper mapper;
  private final HttpClient client;

  @Autowired
  public WeComBotClient(ObjectMapper mapper) {
    this(mapper, HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build());
  }

  WeComBotClient(ObjectMapper mapper, HttpClient client) {
    this.mapper = mapper;
    this.client = client;
  }

  static String extractKey(String url) {
    if (url != null && url.startsWith(ENDPOINT)) {
      String key = url.substring(ENDPOINT.length());
      if (KEY.matcher(key).matches()) {
        return key;
      }
    }
    throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请填写企业微信群机器人的完整官方 Webhook 地址");
  }

  public void send(String key, String content) {
    if (key == null || !KEY.matcher(key).matches()) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请先保存有效的企微机器人地址");
    }
    try {
      String json = mapper.writeValueAsString(Map.of(
          "msgtype", "text", "text", Map.of("content", content)));
      HttpRequest request = HttpRequest.newBuilder(URI.create(ENDPOINT + key))
          .header("Content-Type", "application/json; charset=utf-8")
          .timeout(Duration.ofSeconds(8))
          .POST(HttpRequest.BodyPublishers.ofString(json))
          .build();
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, "企微机器人请求失败，请检查网络或机器人配置");
      }
      var code = mapper.readTree(response.body()).path("errcode");
      if (!code.isInt() || code.asInt() != 0) {
        String suffix = code.isInt() ? "（错误码 " + code.asInt() + "）" : "";
        throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, "企微机器人未接受消息" + suffix);
      }
    } catch (BusinessException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, "企微机器人请求中断");
    } catch (Exception e) {
      // 网络异常可能携带含密钥的 URL。
      throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, "企微机器人连接失败或响应异常，请检查配置");
    }
  }
}
