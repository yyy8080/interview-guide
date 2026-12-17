package interview.guide.modules.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Batch;
import interview.guide.modules.mail.service.RecruitmentInboxClient.Reply;
import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.MimeUtility;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("招聘邮箱 IMAPS 收信")
class RecruitmentInboxClientTest {

  private static final String HOST = "imap.exmail.qq.com";
  private static final String USER = "hr@example.com";
  private static final String AUTH_CODE = UUID.randomUUID().toString();
  private final Store store = mock(Store.class);
  private final Folder inbox = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
  private final UIDFolder uids = (UIDFolder) inbox;
  private final RecruitmentInboxClient client = new RecruitmentInboxClient() {
    @Override
    Store createStore() {
      return store;
    }
  };

  @BeforeEach
  void setup() throws MessagingException {
    when(store.getFolder("INBOX")).thenReturn(inbox);
    when(uids.getUIDValidity()).thenReturn(123L);
    when(uids.getUIDNext()).thenReturn(41L);
  }

  @Test
  @DisplayName("仅允许指定的 IMAPS 主机，配置无效时不建立连接")
  void validatesBeforeConnecting() {
    assertThat(RecruitmentInboxClient.supportsHost(" IMAP.QQ.COM ")).isTrue();
    assertThat(RecruitmentInboxClient.supportsHost(null)).isFalse();
    for (String host : List.of("127.0.0.1", HOST + ".example.com", HOST + ":993", HOST + "@example.com")) {
      assertThatThrownBy(() -> client.read(host, USER, AUTH_CODE, null, null))
          .isInstanceOfSatisfying(BusinessException.class, error ->
              assertThat(error.getCode()).isEqualTo(ErrorCode.MAIL_CONFIG_INVALID.getCode()));
    }
    assertThatThrownBy(() -> client.read(HOST, USER, " ", null, null))
        .isInstanceOf(BusinessException.class);
    verifyNoInteractions(store);
  }

  @Test
  @DisplayName("连接失败只返回脱敏业务错误，不透传底层服务的凭据或异常")
  void hidesProtocolErrors() throws MessagingException {
    doThrow(new MessagingException(USER + AUTH_CODE)).when(store).connect(HOST, 993, USER, AUTH_CODE);
    assertThatThrownBy(() -> read(123L, 0L))
        .isInstanceOfSatisfying(BusinessException.class, error -> {
          assertThat(error.getCode()).isEqualTo(ErrorCode.MAIL_CONFIG_INVALID.getCode());
          assertThat(error.getMessage()).doesNotContain(USER, AUTH_CODE);
          assertThat(error.getCause()).isNull();
        });
    verify(store).close();
  }

  @Test
  @DisplayName("首次开启只记录水位，以只读模式打开收件箱，不删除邮件")
  void initializesBaseline() throws MessagingException {
    assertThat(read(null, null)).isEqualTo(new Batch(123, 40, List.of()));
    verify(store).connect(HOST, 993, USER, AUTH_CODE);
    verify(inbox).open(Folder.READ_ONLY);
    verify(inbox).close(false);
    verify(store).close();
    verify(uids, never()).getMessagesByUID(anyLong(), anyLong());
  }

  @Test
  @DisplayName("邮箱重建后重设基线，不支持 UIDNEXT 时使用最后一封的 UID")
  void resetsBaselineWhenValidityChanges() throws MessagingException {
    Message last = mock(Message.class);
    when(uids.getUIDNext()).thenReturn(-1L);
    when(inbox.getMessageCount()).thenReturn(3);
    when(inbox.getMessage(3)).thenReturn(last);
    when(uids.getUID(last)).thenReturn(88L);
    assertThat(read(122L, 6L)).isEqualTo(new Batch(123, 88, List.of()));
    verify(uids, never()).getMessagesByUID(anyLong(), anyLong());
    verify(last, never()).getHeader(anyString());
  }

  @Test
  @DisplayName("新增邮件已经删除时跨过 UID 空洞，无新增时不反向查询")
  void advancesAcrossDeletedMessages() throws MessagingException {
    when(uids.getMessagesByUID(21, 40)).thenReturn(new Message[0]);
    assertThat(read(123L, 20L)).isEqualTo(new Batch(123, 40, List.of()));
    assertThat(read(123L, 40L)).isEqualTo(new Batch(123, 40, List.of()));
    verify(uids).getMessagesByUID(anyLong(), anyLong());
    verify(inbox, never()).fetch(any(), any());
  }

  @Test
  @DisplayName("解码 MIME 标题并移除嵌套回复前缀，识别回信关联头，不读取正文")
  void recognizesReplyHeadersAndPrefixes() throws Exception {
    String subject = "【招聘】面试邀请";
    Message prefixed = message(21, MimeUtility.encodeText("RE[2]: 回复：Re: " + subject, "UTF-8", "B"));
    Message byParent = message(22, subject);
    header(byParent, "In-Reply-To", "<parent@example.com>");
    Message byThread = message(23, subject);
    header(byThread, "References", "<thread@example.com>");
    header(byThread, "Auto-Submitted", "no");
    Message unrelated = message(24, subject);
    when(uids.getMessagesByUID(21, 40)).thenReturn(new Message[]{prefixed, byParent, byThread, unrelated});
    Batch batch = read(123L, 20L);
    assertThat(batch.lastUid()).isEqualTo(40);
    assertThat(batch.replies()).containsExactly(
        new Reply(21, "alice@example.com", subject),
        new Reply(22, "alice@example.com", subject),
        new Reply(23, "alice@example.com", subject));
    verify(prefixed, never()).getContent();
    verify(prefixed, never()).getInputStream();
  }

  @Test
  @DisplayName("忽略自动回复、退信、异常发件人和无标题邮件，继续推进水位")
  void skipsNonHumanOrAmbiguousReplies() throws MessagingException {
    Message auto = message(21, "Re: 面试");
    header(auto, "Auto-Submitted", "auto-replied");
    Message bounced = message(22, "Re: 面试");
    header(bounced, "Return-Path", "<>");
    Message multipleSenders = message(23, "Re: 面试");
    header(multipleSenders, "From", "a@example.org, b@example.org");
    Message duplicateFrom = message(24, "Re: 面试");
    header(duplicateFrom, "From", "a@example.org", "b@example.org");
    Message invalidFrom = message(25, "Re: 面试");
    header(invalidFrom, "From", "not-an-address");
    Message autoSubject = message(26, "Re: 自动回复：面试");
    Message emptySubject = message(27, "回复： ");
    when(uids.getMessagesByUID(21, 40)).thenReturn(new Message[]{
        auto, bounced, multipleSenders, duplicateFrom, invalidFrom, autoSubject, emptySubject});
    assertThat(read(123L, 20L)).isEqualTo(new Batch(123, 40, List.of()));
  }

  @Test
  @DisplayName("逐封跳过含 NUL、控制字符、重复主题或超长字段的邮件，保留同批合法回复并推进水位")
  void skipsUnsafeDatabaseValuesWithoutBlockingBatch() throws MessagingException {
    Message nulSender = message(21, "Re: 面试");
    header(nulSender, "From", "ali\0ce@example.org");
    Message nulSubject = message(22, "Re: 面\0试");
    Message encodedNul = message(23, "=?UTF-8?Q?Re=3A_bad=00title?=");
    Message control = message(24, "Re: 面\u007f试");
    Message duplicate = message(25, "Re: 面试");
    header(duplicate, "Subject", "Re: 面试", "Re: 复试");
    Message longSender = message(26, "Re: 面试");
    header(longSender, "From", "a".repeat(256) + "@example.org");
    Message longSubject = message(27, "Re: " + "试".repeat(256));
    Message oversized = message(28, "Re: ".repeat(2100) + "面试");
    String allowed = "试".repeat(254) + "🌟";
    Message valid = message(29, "Re: " + allowed);
    when(uids.getMessagesByUID(21, 40)).thenReturn(new Message[]{
        nulSender, nulSubject, encodedNul, control, duplicate, longSender, longSubject, oversized, valid});

    Batch batch = read(123L, 20L);

    assertThat(batch.replies()).containsExactly(new Reply(29, "alice@example.com", allowed));
    assertThat(batch.lastUid()).isEqualTo(40);
  }

  @Test
  @DisplayName("乱序且 UID 不连续时每次最多读 50 封的头，剩余邮件留到下一批")
  void pagesByUidWithoutSkippingMessages() throws MessagingException {
    Message[] messages = new Message[51];
    for (int i = 0; i < messages.length; i++) {
      messages[i] = message(600 - 10L * i, "Re: 面试");
    }
    when(uids.getUIDNext()).thenReturn(601L);
    when(uids.getMessagesByUID(1, 600)).thenReturn(messages);
    when(uids.getMessagesByUID(591, 600)).thenReturn(new Message[]{messages[0]});
    Batch first = read(123L, 0L);
    assertThat(first.lastUid()).isEqualTo(590);
    assertThat(first.replies()).hasSize(50);
    verify(inbox).fetch(argThat(items -> items.length == 50), any(FetchProfile.class));
    verify(messages[0], never()).getHeader(anyString());
    Batch second = read(123L, first.lastUid());
    assertThat(second.replies()).containsExactly(new Reply(600, "alice@example.com", "面试"));
    assertThat(second.lastUid()).isEqualTo(600);
  }

  private Batch read(Long validity, Long lastUid) {
    return client.read(HOST, USER, AUTH_CODE, validity, lastUid);
  }

  private Message message(long uid, String subject) throws MessagingException {
    Message message = mock(Message.class);
    when(uids.getUID(message)).thenReturn(uid);
    header(message, "From", "Alice <Alice@Example.com>");
    header(message, "Subject", subject);
    return message;
  }

  private void header(Message message, String name, String... values) throws MessagingException {
    when(message.getHeader(name)).thenReturn(values);
  }
}
