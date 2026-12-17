package interview.guide.modules.mail.service;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.InternetHeaders;
import jakarta.mail.internet.MimeUtility;
import java.io.ByteArrayInputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 仅读取招聘收件箱的新增邮件头；不下载正文、附件，不改变已读状态。 */
@Component
public class RecruitmentInboxClient {

  private static final Set<String> HOSTS = Set.of(
      "imap.exmail.qq.com", "imap.qq.com", "imap.163.com", "imap.126.com",
      "imap.aliyun.com", "imap.qiye.aliyun.com", "imap.gmail.com", "outlook.office365.com");
  private static final int BATCH_SIZE = 50;
  private static final int IMAPS_PORT = 993;
  private static final int MAX_RAW_HEADER_LENGTH = 8192;
  private static final int MAX_THREAD_VALUE_LENGTH = 255;
  private static final List<String> HEADERS = List.of(
      "From", "Subject", "In-Reply-To", "References", "Auto-Submitted", "X-Autoreply",
      "X-Autorespond", "Precedence", "Return-Path");
  private static final Pattern REPLY_PREFIX = Pattern.compile(
      "(?i)(?:re|reply|回复|回覆|答复|答覆)(?:\\[\\d+\\])?\\h*[:：]\\h*");
  private static final Pattern AUTO_PREFIX = Pattern.compile(
      "(?i)^(?:自动回复|自动答复|自動回覆|auto(?:matic)?[ -]?(?:reply|response)|out of office)\\h*[:：]");
  private static final Pattern AUTOMATED_PRECEDENCE = Pattern.compile("(?i)bulk|list|junk|auto[_-]?reply");

  public record Batch(long uidValidity, long lastUid, List<Reply> replies) {}

  /** 仅 IMAP 邮件有正数 UID。企微由独立的 mail_id 摘要去重。 */
  public record Reply(long uid, String sender, String subject) {}

  public static boolean supportsHost(String host) {
    return host != null && HOSTS.contains(host.strip().toLowerCase(Locale.ROOT));
  }

  public Batch read(String host, String username, String password, Long previousValidity, Long lastUid) {
    if (!supportsHost(host) || username == null || username.isBlank()
        || password == null || password.isBlank()) {
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID, "请选择支持的收件服务器并填写邮箱和授权码");
    }
    try (Store store = createStore()) {
      store.connect(host.strip().toLowerCase(Locale.ROOT), IMAPS_PORT, username.strip(), password);
      Folder inbox = store.getFolder("INBOX");
      inbox.open(Folder.READ_ONLY);
      try {
        return readBatch(inbox, previousValidity, lastUid);
      } finally {
        inbox.close(false);
      }
    } catch (BusinessException e) {
      throw e;
    } catch (MessagingException | RuntimeException e) {
      // 协议错误可能包含账号、凭据或原始邮件头，不能记录或对外传递原始异常。
      throw new BusinessException(ErrorCode.MAIL_CONFIG_INVALID,
          "读取招聘收件箱失败，请检查 IMAP 服务、邮箱账号和授权码");
    }
  }

  Store createStore() throws MessagingException {
    Properties props = new Properties();
    props.setProperty("mail.imaps.ssl.enable", "true");
    props.setProperty("mail.imaps.ssl.checkserveridentity", "true");
    props.setProperty("mail.imaps.peek", "true");
    props.setProperty("mail.imaps.connectiontimeout", "8000");
    props.setProperty("mail.imaps.timeout", "10000");
    props.setProperty("mail.imaps.writetimeout", "10000");
    return Session.getInstance(props).getStore("imaps");
  }

  private Batch readBatch(Folder inbox, Long previousValidity, Long lastUid) throws MessagingException {
    if (!(inbox instanceof UIDFolder uids)) {
      throw new MessagingException("当前收件箱不支持 UID");
    }
    long validity = uids.getUIDValidity();
    long latest = uids.getUIDNext() - 1;
    if (latest < 0) {
      int count = inbox.getMessageCount();
      latest = count == 0 ? 0 : uids.getUID(inbox.getMessage(count));
    }
    if (validity <= 0 || latest < 0) {
      throw new MessagingException("无法获取收件箱水位");
    }
    // 首次开启或服务端重建邮箱只记水位，不能把历史邮件当成新回复。
    if (previousValidity == null || previousValidity != validity || lastUid == null || lastUid < 0) {
      return new Batch(validity, latest, List.of());
    }
    if (lastUid >= latest) {
      return new Batch(validity, lastUid, List.of());
    }

    // UID 可以不连续；先按 UID 选出最早的一批，再一次性预取必要的头字段。
    TreeMap<Long, Message> batch = new TreeMap<>();
    boolean hasMore = false;
    for (Message message : uids.getMessagesByUID(lastUid + 1, latest)) {
      if (message == null || message.isExpunged()) {
        continue;
      }
      long uid = uids.getUID(message);
      if (uid > lastUid && uid <= latest) {
        batch.put(uid, message);
        if (batch.size() > BATCH_SIZE) {
          batch.pollLastEntry();
          hasMore = true;
        }
      }
    }
    if (batch.isEmpty()) {
      return new Batch(validity, latest, List.of());
    }
    FetchProfile headers = new FetchProfile();
    HEADERS.forEach(headers::add);
    inbox.fetch(batch.values().toArray(Message[]::new), headers);
    List<Reply> replies = new ArrayList<>();
    for (var entry : batch.entrySet()) {
      Reply reply = parseReply(entry.getKey(), entry.getValue()::getHeader);
      if (reply != null) {
        replies.add(reply);
      }
    }
    return new Batch(validity, hasMore ? batch.lastKey() : latest, List.copyOf(replies));
  }

  /** 企业微信只传入已截取的 EML 头，复用 IMAP 的地址、主题及自动回复过滤逻辑。 */
  static Reply parseWeComHeaders(String headers) {
    if (headers == null || headers.isBlank()) {
      return null;
    }
    try {
      var fields = new InternetHeaders(new ByteArrayInputStream(headers.getBytes(StandardCharsets.UTF_8)), true);
      return parseReply(0, fields::getHeader);
    } catch (MessagingException | IllegalArgumentException e) {
      // 单封格式损坏不阻塞整个窗口，不能输出原始邮件信息。
      return null;
    }
  }

  @FunctionalInterface
  private interface Headers {
    String[] getHeader(String name) throws MessagingException;
  }

  private static Reply parseReply(long uid, Headers message) throws MessagingException {
    String auto = header(message, "Auto-Submitted");
    if ((!auto.isEmpty() && !auto.equalsIgnoreCase("no"))
        || !header(message, "X-Autoreply").isEmpty() || !header(message, "X-Autorespond").isEmpty()
        || AUTOMATED_PRECEDENCE.matcher(header(message, "Precedence")).matches()
        || header(message, "Return-Path").equals("<>")) {
      return null;
    }
    String from = singleHeader(message, "From");
    String rawSubject = singleHeader(message, "Subject");
    if (from == null || rawSubject == null) {
      return null;
    }
    try {
      InternetAddress[] senders = InternetAddress.parseHeader(from, true);
      if (senders.length != 1 || senders[0].isGroup()) {
        return null;
      }
      senders[0].validate();
      String sender = senders[0].getAddress().toLowerCase(Locale.ROOT);
      if (!validThreadValue(sender) || !validThreadValue(MailDeliveryService.maskEmail(sender))) {
        return null;
      }
      String subject = MimeUtility.decodeText(MimeUtility.unfold(rawSubject)).strip();
      boolean reply = !header(message, "In-Reply-To").isEmpty() || !header(message, "References").isEmpty();
      Matcher prefix = REPLY_PREFIX.matcher(subject);
      while (prefix.lookingAt()) {
        reply = true;
        prefix.region(prefix.end(), subject.length());
      }
      subject = subject.substring(prefix.regionStart()).strip();
      if (!reply || !validThreadValue(subject) || AUTO_PREFIX.matcher(subject).find()) {
        return null;
      }
      return new Reply(uid, sender, subject);
    } catch (AddressException | UnsupportedEncodingException | IllegalArgumentException e) {
      // 单封邮件头格式错误时跳过该封，不阻塞后续正常回复的游标。
      return null;
    }
  }

  private static String singleHeader(Headers message, String name) throws MessagingException {
    String[] values = message.getHeader(name);
    if (values == null || values.length != 1 || values[0] == null
        || values[0].length() > MAX_RAW_HEADER_LENGTH || values[0].indexOf('\0') >= 0) {
      return null;
    }
    return values[0].strip();
  }

  // 解码后再次校验：PostgreSQL 文本不接受 NUL，邮件关联字段和脱敏发件人均为 VARCHAR(255)。
  private static boolean validThreadValue(String value) {
    return !value.isBlank() && value.codePointCount(0, value.length()) <= MAX_THREAD_VALUE_LENGTH
        && value.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
  }

  private static String header(Headers message, String name) throws MessagingException {
    String[] values = message.getHeader(name);
    return values == null || values.length == 0 || values[0] == null ? "" : values[0].strip();
  }
}
