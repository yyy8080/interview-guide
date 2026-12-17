package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

@DisplayName("企业微信群机器人客户端")
class WeComBotClientTest {

  private static final String ENDPOINT = "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=";
  private final String key = UUID.randomUUID().toString();
  private final HttpClient http = mock(HttpClient.class);
  private final WeComBotClient client = new WeComBotClient(new ObjectMapper(), http);

  @Test
  @DisplayName("只接受官方 HTTPS 地址及单个合法 key，拒绝伪造域名、额外参数及非法长度")
  void validatesOfficialUrlAndKey() {
    for (String valid : List.of(key, "Aa_9".repeat(2), "Z".repeat(128))) {
      assertThat(WeComBotClient.extractKey(ENDPOINT + valid)).isEqualTo(valid);
    }
    assertThrows(BusinessException.class, () -> WeComBotClient.extractKey(null));
    for (String invalid : List.of(
        ENDPOINT.replace("https:", "http:") + key,
        ENDPOINT.replace(".com/", ".com.example.org/") + key,
        ENDPOINT.replace(".com/", ".com@example.org/") + key,
        ENDPOINT.replace("/send?", "/other?") + key,
        ENDPOINT, ENDPOINT + "a".repeat(7), ENDPOINT + "a".repeat(129),
        ENDPOINT + key + "&key=another", ENDPOINT + key + "#fragment",
        ENDPOINT + key + "%2F", ENDPOINT + key + "\n")) {
      var error = assertThrows(BusinessException.class, () -> WeComBotClient.extractKey(invalid));
      assertThat(error.getCode()).isEqualTo(ErrorCode.MAIL_CONFIG_INVALID.getCode());
      assertThat(error.getMessage()).doesNotContain(key, ENDPOINT);
    }
  }

  @Test
  @DisplayName("发送前再次验证密钥，非法参数不发起网络请求")
  void rejectsInvalidStoredKey() {
    var error = assertThrows(BusinessException.class, () -> client.send(key + "&extra=1", "通知"));
    assertThat(error.getCode()).isEqualTo(ErrorCode.MAIL_CONFIG_INVALID.getCode());
    assertThat(error.getMessage()).doesNotContain(key);
    verifyNoInteractions(http);
  }

  @Test
  @DisplayName("向官方地址提交 JSON，HTTP 200 且整数 errcode 为 0 才算成功")
  void sendsToOfficialEndpoint() throws Exception {
    respond(200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
    client.send(key, "招聘通知测试");

    ArgumentCaptor<HttpRequest> request = ArgumentCaptor.captor();
    verify(http).send(request.capture(), any());
    assertThat(request.getValue().uri().toString()).isEqualTo(ENDPOINT + key);
    assertThat(request.getValue().method()).isEqualTo("POST");
    assertThat(request.getValue().headers().firstValue("Content-Type"))
        .contains("application/json; charset=utf-8");
  }

  @ParameterizedTest
  @ValueSource(ints = {302, 403, 500})
  @DisplayName("非 200 响应即使包含成功码也按失败处理")
  void rejectsHttpFailure(int status) throws Exception {
    respond(status, "{\"errcode\":0}");
    assertSafeFailure();
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"errcode\":null}", "{\"errcode\":\"0\"}",
      "{\"errcode\":false}", "{\"errcode\":0.5}", "invalid JSON"})
  @DisplayName("拒绝响应中缺失、类型不符的错误码及非 JSON 响应")
  void rejectsInvalidResponses(String body) throws Exception {
    respond(200, body);
    assertSafeFailure();
  }

  @Test
  @DisplayName("企微拒收时只报告数字错误码，不暴露原始响应中的密钥")
  void redactsServerMessage() throws Exception {
    respond(200, "{\"errcode\":93000,\"errmsg\":\"" + ENDPOINT + key + "\"}");
    assertThat(assertSafeFailure().getMessage()).contains("93000");
  }

  @Test
  @DisplayName("网络异常含完整 Webhook 时不向上层传播敏感信息")
  void redactsTransportFailure() throws Exception {
    when(http.send(any(), any())).thenThrow(new IOException(ENDPOINT + key));
    assertSafeFailure();
  }

  @Test
  @DisplayName("请求中断时保留线程中断标记并隐藏原始异常")
  void restoresInterruptFlag() throws Exception {
    when(http.send(any(), any())).thenThrow(new InterruptedException(ENDPOINT + key));
    try {
      assertSafeFailure();
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  private void respond(int status, String body) throws IOException, InterruptedException {
    HttpResponse<String> response = mock();
    when(response.statusCode()).thenReturn(status);
    when(response.body()).thenReturn(body);
    when(http.<String>send(any(), any())).thenReturn(response);
  }

  private BusinessException assertSafeFailure() {
    var error = assertThrows(BusinessException.class, () -> client.send(key, "招聘通知测试"));
    assertThat(error.getCode()).isEqualTo(ErrorCode.MAIL_SEND_FAILED.getCode());
    assertThat(error.getMessage()).doesNotContain(key, ENDPOINT);
    assertThat(error.getCause()).isNull();
    return error;
  }
}
