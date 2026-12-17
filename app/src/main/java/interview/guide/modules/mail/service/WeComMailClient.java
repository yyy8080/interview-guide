package interview.guide.modules.mail.service;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.mail.model.WeComEmailAccountDTO;
import interview.guide.modules.mail.service.MailSettingsService.ResolvedMailConfig;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 企业微信邮件 API 客户端。
 * <ul>
 *   <li>获取并缓存 {@code access_token}：{@code GET /cgi-bin/gettoken}</li>
 *   <li>发送邮件（含可选 {@code invite.ics} 附件）：{@code POST /cgi-bin/exmail/app/compose_send}</li>
 *   <li>查询应用邮箱主账号与别名：{@code POST /cgi-bin/exmail/app/get_email_alias}</li>
 *   <li>查询应用收件箱及邮件头：{@code get_mail_list}、{@code read_mail}</li>
 * </ul>
 * 参考文档：<a href="https://developer.work.weixin.qq.com/document/path/95486">企业微信邮件 API 概述</a>
 */
@Slf4j
@Component
public class WeComMailClient {

  public static final String DEFAULT_BASE_URL = "https://qyapi.weixin.qq.com";

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
  private static final long TOKEN_REFRESH_LEAD_SECONDS = 300L;
  private static final String ICS_FILE_NAME = "invite.ics";
  private static final String READ_MAIL = "/cgi-bin/exmail/app/read_mail";
  private static final int INVALID_MAIL_ID = 710004;
  private static final int MAX_JSON_BYTES = 4 * 1024 * 1024;
  private static final int MAX_EML_PREFIX = 128 * 1024;
  private static final Pattern END_OF_HEADERS = Pattern.compile("\r\n\r\n|\n\n|\r\r");
  // read_mail 只能返回完整 EML。放宽单字段流式解析上限，不放宽普通 JSON 响应的大小限制。
  private static final JsonFactory MAIL_JSON = JsonFactory.builder()
      .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
      .streamReadConstraints(StreamReadConstraints.builder()
          .maxStringLength(256 * 1024 * 1024).maxDocumentLength(256 * 1024 * 1024).build())
      .build();

  private final ObjectMapper objectMapper;
  private final HttpClient httpClient;
  private final Clock clock;
  private final ConcurrentHashMap<String, CachedToken> tokenCache = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Object> tokenLocks = new ConcurrentHashMap<>();

  @Autowired
  public WeComMailClient(ObjectMapper objectMapper) {
    this(
        objectMapper,
        HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(),
        Clock.systemUTC()
    );
  }

  WeComMailClient(ObjectMapper objectMapper, HttpClient httpClient, Clock clock) {
    this.objectMapper = objectMapper;
    this.httpClient = httpClient;
    this.clock = clock;
  }

  /**
   * 通过企业微信应用发送邮件（调用接口的应用自动成为发件人）
   */
  public void sendMail(ResolvedMailConfig config, String to, String subject, String body, String ics) {
    if (!config.enabled()) {
      throw new BusinessException(ErrorCode.MAIL_NOT_CONFIGURED);
    }
    validateCredentials(config);

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("to", Map.of("emails", List.of(to)));
    payload.put("subject", subject == null ? "" : subject);
    payload.put("content", body == null ? "" : body);
    payload.put("content_type", "text");
    if (ics != null && !ics.isBlank()) {
      String encodedIcs = Base64.getEncoder().encodeToString(ics.getBytes(StandardCharsets.UTF_8));
      payload.put("attachment_list", List.of(Map.of(
          "file_name", ICS_FILE_NAME,
          "content", encodedIcs
      )));
    }

    String requestJson = serializeJson(payload);
    JsonNode response = postWithTokenRetry(config, "/cgi-bin/exmail/app/compose_send", requestJson);
    requireSuccess(response, "企业微信邮件发送");
  }

  /**
   * 查询企业微信应用分配的主发信邮箱与别名邮箱（可用于连通性校验）
   */
  public WeComEmailAccountDTO queryAppEmailAccount(ResolvedMailConfig config) {
    validateCredentials(config);
    JsonNode response = postWithTokenRetry(config, "/cgi-bin/exmail/app/get_email_alias", "{}");
    requireSuccess(response, "查询企业微信应用邮箱");
    String email = response.path("email").asString("");
    List<String> aliases = new ArrayList<>();
    JsonNode aliasNode = response.path("alias_list");
    if (aliasNode.isArray()) {
      for (JsonNode item : aliasNode) {
        String alias = item.asString("").trim();
        if (!alias.isEmpty()) {
          aliases.add(alias);
        }
      }
    }
    return new WeComEmailAccountDTO(email, List.copyOf(aliases));
  }

  public record InboxPage(List<String> mailIds, String nextCursor) {
    @Override
    public String toString() {
      return "InboxPage[count=" + mailIds.size() + ", hasMore=" + (nextCursor != null) + "]";
    }
  }

  /** 按秒查询应用邮箱的收件列表。第一页不传 cursor，末页不向调用方返回游标。 */
  public InboxPage listInbox(ResolvedMailConfig config, long beginTime, long endTime,
                             String cursor, int limit) {
    validateCredentials(config);
    if (beginTime < 0 || endTime < beginTime || endTime > 0xffff_ffffL || limit <= 0 || limit > 1000) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "企业微信收件查询时间或分页参数无效");
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("begin_time", beginTime);
    payload.put("end_time", endTime);
    if (cursor != null && !cursor.isBlank()) {
      payload.put("cursor", cursor);
    }
    payload.put("limit", limit);
    JsonNode response = postWithTokenRetry(
        config, "/cgi-bin/exmail/app/get_mail_list", serializeJson(payload));
    requireSuccess(response, "查询企业微信收件列表");
    JsonNode list = response.path("mail_list");
    JsonNode more = response.path("has_more");
    if (!list.isArray() || list.size() > limit || !more.isInt()
        || (more.asInt() != 0 && more.asInt() != 1)) {
      throw invalidResponse();
    }
    var ids = new LinkedHashSet<String>();
    for (JsonNode mail : list) {
      ids.add(requiredString(mail.path("mail_id")));
    }
    String next = more.asInt() == 1 ? requiredString(response.path("next_cursor")) : null;
    if (next != null && next.equals(cursor)) {
      throw invalidResponse();
    }
    return new InboxPage(List.copyOf(ids), next);
  }

  /** 仅返回 EML 头部。邮件已移除或邮件头无法识别时跳过该封，权限等错误仍交由上层处理。 */
  public String readMailHeaders(ResolvedMailConfig config, String mailId) {
    validateCredentials(config);
    if (mailId == null || mailId.isBlank()) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "企业微信邮件 ID 不能为空");
    }
    JsonNode response = postWithTokenRetry(config, READ_MAIL, serializeJson(Map.of("mail_id", mailId)));
    if (response.path("errcode").asInt() == INVALID_MAIL_ID) {
      return "";
    }
    requireSuccess(response, "读取企业微信邮件");
    if (!response.path("headers").isString()) {
      throw invalidResponse();
    }
    return response.path("headers").asString();
  }

  /** 清空内存中的 access_token 缓存（配置变更或测试时可调用） */
  public void clearTokenCache() {
    tokenCache.clear();
  }

  private JsonNode postWithTokenRetry(ResolvedMailConfig config, String apiPath, String requestJson) {
    String baseUrl = resolveBaseUrl(config.wecomApiBaseUrl());
    String cacheKey = buildCacheKey(baseUrl, config.wecomCorpId(), config.wecomSecret());

    String token = getAccessToken(baseUrl, config.wecomCorpId(), config.wecomSecret(), cacheKey, false);
    JsonNode response = executePost(baseUrl, apiPath, token, requestJson);
    int errcode = response.path("errcode").asInt(0);
    if (isTokenInvalidError(errcode)) {
      log.info("企业微信 access_token 已失效(errcode={})，刷新后重试", errcode);
      token = getAccessToken(baseUrl, config.wecomCorpId(), config.wecomSecret(), cacheKey, true);
      response = executePost(baseUrl, apiPath, token, requestJson);
    }
    return response;
  }

  private String getAccessToken(String baseUrl, String corpId, String corpSecret, String cacheKey,
                                boolean forceRefresh) {
    Instant now = clock.instant();
    if (!forceRefresh) {
      CachedToken cached = tokenCache.get(cacheKey);
      if (cached != null && cached.expiresAt().isAfter(now)) {
        return cached.accessToken();
      }
    } else {
      tokenCache.remove(cacheKey);
    }

    Object lock = tokenLocks.computeIfAbsent(cacheKey, ignored -> new Object());
    synchronized (lock) {
      Instant currentNow = clock.instant();
      if (!forceRefresh) {
        CachedToken cached = tokenCache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(currentNow)) {
          return cached.accessToken();
        }
      }
      CachedToken refreshed = fetchAccessToken(baseUrl, corpId, corpSecret);
      tokenCache.put(cacheKey, refreshed);
      return refreshed.accessToken();
    }
  }

  private CachedToken fetchAccessToken(String baseUrl, String corpId, String corpSecret) {
    URI uri = URI.create(baseUrl + "/cgi-bin/gettoken?corpid=" + urlEncode(corpId)
        + "&corpsecret=" + urlEncode(corpSecret));
    HttpRequest request = HttpRequest.newBuilder(uri)
        .timeout(REQUEST_TIMEOUT)
        .header("Accept", "application/json")
        .GET()
        .build();

    JsonNode body = sendRequest(request, "/cgi-bin/gettoken");
    requireSuccess(body, "获取企业微信 access_token");
    String token = requiredString(body.path("access_token"));
    JsonNode ttl = body.path("expires_in");
    if (!ttl.isInt() || ttl.asInt() <= 0) {
      throw invalidResponse();
    }
    long expiresIn = ttl.asInt();
    long cacheSeconds = expiresIn > TOKEN_REFRESH_LEAD_SECONDS
        ? expiresIn - TOKEN_REFRESH_LEAD_SECONDS
        : Math.max(1L, expiresIn / 2);
    return new CachedToken(token, clock.instant().plusSeconds(cacheSeconds));
  }

  private JsonNode executePost(String baseUrl, String apiPath, String accessToken, String requestJson) {
    URI uri = URI.create(baseUrl + apiPath + "?access_token=" + urlEncode(accessToken));
    HttpRequest request = HttpRequest.newBuilder(uri)
        .timeout(REQUEST_TIMEOUT)
        .header("Content-Type", "application/json; charset=UTF-8")
        .header("Accept", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
        .build();
    return sendRequest(request, apiPath);
  }

  private JsonNode sendRequest(HttpRequest request, String endpointLabel) {
    try {
      HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (InputStream body = response.body()) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
          throw new BusinessException(ErrorCode.MAIL_SEND_FAILED,
              "企业微信接口响应异常(" + endpointLabel + "): HTTP " + response.statusCode());
        }
        // ofInputStream 在收到响应头后即返回，正文卡住时仍需主动中断，避免阻塞后续轮询。
        var deadline = CompletableFuture.runAsync(() -> {
          try {
            body.close();
          } catch (IOException e) {
            log.warn("企业微信超时响应流关闭失败: endpoint={}", endpointLabel);
          }
        }, CompletableFuture.delayedExecutor(REQUEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS));
        try {
          JsonNode result = READ_MAIL.equals(endpointLabel) ? readMailResponse(body) : readJson(body);
          if (result == null || !result.path("errcode").isInt()) {
            throw invalidResponse();
          }
          return result;
        } finally {
          deadline.cancel(false);
        }
      }
    } catch (BusinessException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, "调用企业微信接口被中断: " + endpointLabel);
    } catch (IOException e) {
      log.warn("调用企业微信接口网络异常: endpoint={}, error={}", endpointLabel, e.getClass().getSimpleName());
      throw new BusinessException(ErrorCode.MAIL_SEND_FAILED,
          "调用企业微信接口失败(" + endpointLabel + "): 网络连接异常");
    } catch (RuntimeException e) {
      // 原始 HTTP / JSON 异常可能带 URL、token 或邮件内容。
      throw invalidResponse();
    }
  }

  private JsonNode readJson(InputStream body) throws IOException {
    byte[] bytes = body.readNBytes(MAX_JSON_BYTES + 1);
    if (bytes.length > MAX_JSON_BYTES) {
      throw invalidResponse();
    }
    return objectMapper.reader(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
        DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
  }

  private JsonNode readMailResponse(InputStream body) {
    var result = objectMapper.createObjectNode();
    // Jackson 3.1 的 UTF8StreamJsonParser 在大段转义换行处可能越界，改用同样流式的字符解析器。
    var reader = new InputStreamReader(body, StandardCharsets.UTF_8.newDecoder());
    try (var parser = MAIL_JSON.createParser(ObjectReadContext.empty(), reader)) {
      if (parser.nextToken() != JsonToken.START_OBJECT) {
        throw invalidResponse();
      }
      while (parser.nextToken() != JsonToken.END_OBJECT) {
        if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
          throw invalidResponse();
        }
        String field = parser.currentName();
        JsonToken value = parser.nextToken();
        if ("errcode".equals(field) && value == JsonToken.VALUE_NUMBER_INT) {
          result.put("errcode", parser.getIntValue());
        } else if ("mail_data".equals(field) && value == JsonToken.VALUE_STRING) {
          var prefix = new EmlPrefixWriter();
          parser.readString(prefix);
          result.put("headers", prefix.headers());
        } else {
          parser.skipChildren();
        }
      }
      if (parser.nextToken() != null) {
        throw invalidResponse();
      }
    }
    return result;
  }

  /** Jackson 的 readString(Writer) 分块解码 JSON 字符串，不在内存中展开完整邮件或附件。 */
  private static final class EmlPrefixWriter extends StringWriter {
    private boolean complete;

    @Override
    public void write(char[] buffer, int offset, int length) {
      int previous = getBuffer().length();
      if (complete || previous >= MAX_EML_PREFIX) {
        return;
      }
      super.write(buffer, offset, Math.min(length, MAX_EML_PREFIX - previous));
      // 原始 EML 已遇到空行后即丢弃剩余内容；空行可能跨越两个解码块。
      var end = END_OF_HEADERS.matcher(getBuffer());
      if (end.find(Math.max(0, previous - 3)) && getBuffer().indexOf(":") >= 0) {
        getBuffer().setLength(end.end());
        complete = true;
      }
    }

    String headers() {
      String eml = toString();
      if (!eml.contains(":")) {
        // 部分网关把整个 EML 包在 Base64 中。截断时只解码完整的四字节组。
        String encoded = eml.replaceAll("[ \t\r\n]", "");
        if (eml.length() == MAX_EML_PREFIX) {
          encoded = encoded.substring(0, encoded.length() / 4 * 4);
        }
        try {
          eml = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
          return "";
        }
      }
      var end = END_OF_HEADERS.matcher(eml);
      if (!end.find() || eml.startsWith("\r") || eml.startsWith("\n")) {
        return "";
      }
      return eml.substring(0, end.end());
    }
  }

  private String serializeJson(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (Exception e) {
      throw new BusinessException(ErrorCode.INTERNAL_ERROR, "序列化企业微信邮件请求失败");
    }
  }

  static void validateCredentials(ResolvedMailConfig config) {
    if (config.wecomCorpId() == null || config.wecomCorpId().isBlank()
        || config.wecomSecret() == null || config.wecomSecret().isBlank()) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "企业微信 CorpID 与邮件应用 Secret 不能为空");
    }
    String baseUrl = resolveBaseUrl(config.wecomApiBaseUrl());
    try {
      URI uri = URI.create(baseUrl);
      if (("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
          && uri.getHost() != null && uri.getUserInfo() == null
          && uri.getQuery() == null && uri.getFragment() == null) {
        return;
      }
    } catch (IllegalArgumentException e) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "企业微信 API 地址格式不正确");
    }
    throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "企业微信 API 地址须为有效的 HTTPS 或 HTTP 服务地址");
  }

  static String resolveBaseUrl(String configuredBaseUrl) {
    if (configuredBaseUrl == null || configuredBaseUrl.isBlank()) {
      return DEFAULT_BASE_URL;
    }
    String trimmed = configuredBaseUrl.trim();
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed.isEmpty() ? DEFAULT_BASE_URL : trimmed;
  }

  private static boolean isTokenInvalidError(int errcode) {
    // 40001: invalid credential, 40014: invalid access_token, 42001: access_token expired
    return errcode == 40001 || errcode == 40014 || errcode == 42001;
  }

  private static String buildCacheKey(String baseUrl, String corpId, String corpSecret) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest((baseUrl + "|" + corpId + "|" + corpSecret).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static String urlEncode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static void requireSuccess(JsonNode response, String operation) {
    int code = response.path("errcode").asInt();
    if (code != 0) {
      // errmsg 可能包含密钥、请求参数和邮件数据，只报告数字错误码。
      throw new BusinessException(ErrorCode.MAIL_SEND_FAILED, operation + "失败（错误码 " + code + "）");
    }
  }

  private static String requiredString(JsonNode node) {
    if (!node.isString() || node.asString().isBlank() || node.asString().length() > 8192
        || node.asString().chars().anyMatch(Character::isISOControl)) {
      throw invalidResponse();
    }
    return node.asString();
  }

  private static BusinessException invalidResponse() {
    return new BusinessException(ErrorCode.MAIL_SEND_FAILED, "企业微信接口响应格式异常");
  }

  private record CachedToken(String accessToken, Instant expiresAt) {
  }
}
