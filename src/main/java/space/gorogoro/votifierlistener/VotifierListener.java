package space.gorogoro.votifierlistener;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.model.VotifierEvent;

public class VotifierListener extends JavaPlugin implements Listener{

  private static final Pattern JAVA_NAME = Pattern.compile("^[_a-zA-Z0-9]{3,16}$");
  private static final Pattern BEDROCK_NAME_BODY = Pattern.compile("^[_a-zA-Z0-9]+$");

  // 設定の値が範囲外のときに使う既定値(jar 内の config.yml と同じ値)
  private static final int DEFAULT_JOIN_GIFT_DELAY_TICKS = 100;
  private static final int DEFAULT_GIFT_COMMAND_INTERVAL_TICKS = 10;
  private static final double DEFAULT_OFFLINE_VOTE_START_MESSAGE_SECONDS = 10;

  // 渡しきれなかった分を offline-vote-list に戻すときに、投票サイトの欄に入れる文字列(SHA-256 にして保存する)
  private static final String REQUEUE_SERVICE_NAME = "VotifierListener:requeue";

  // 起動時に一度だけ読み込んで保持する設定
  private int joinGiftDelayTicks = DEFAULT_JOIN_GIFT_DELAY_TICKS;
  private int giftCommandIntervalTicks = DEFAULT_GIFT_COMMAND_INTERVAL_TICKS;
  private double offlineVoteStartMessageSeconds = DEFAULT_OFFLINE_VOTE_START_MESSAGE_SECONDS;

  // 特典の待ち行列とログイン後に遅らせている予定(どちらもメインスレッドだけで触る)。
  // 1 人の予定は、offline-vote-list の行・delayedJoins・queue のどれか 1 か所にだけ置く
  private final LinkedHashMap<UUID, GiftJob> queue = new LinkedHashMap<UUID, GiftJob>();
  private final Map<UUID, GiftJob> delayedJoins = new HashMap<UUID, GiftJob>();
  private BukkitTask queueTask; // 動いていなければ null

  // 1 人分の特典の予定
  private static class GiftJob {
    final UUID uuid;
    String name;
    long loginSets;      // ログイン時の分で、まだ始めていない vote-command-list の回数
    long remainingVotes; // vote-command-list-remaining でまとめて渡す回数(まだ始めていない分)
    long voteSets;       // 投票時の分で、まだ始めていない vote-command-list の回数
    final Deque<String> currentCommands = new ArrayDeque<String>(); // 実行中の 1 回分の残りのコマンド
    boolean gaveLogin;   // ログイン時の分を 1 回以上始めたか(offline-vote-message を送るか)
    boolean gaveVote;    // 投票時の分を 1 回以上始めたか(vote-message を送るか)
    BukkitTask delayTask; // ログイン後に遅らせているタスク(遅らせていなければ null)

    GiftJob(UUID uuid, String name) {
      this.uuid = uuid;
      this.name = name;
    }

    void merge(GiftJob other) {
      name = other.name;
      loginSets += other.loginSets;
      remainingVotes += other.remainingVotes;
      voteSets += other.voteSets;
      gaveLogin |= other.gaveLogin;
      gaveVote |= other.gaveVote;
    }

    // まだ始めていない回数(途中まで実行した 1 回分は、渡したものとして数えない)
    long notStartedCount() {
      return loginSets + remainingVotes + voteSets;
    }

    boolean isDone() {
      return currentCommands.isEmpty() && notStartedCount() == 0;
    }
  }

  @Override
  public void onEnable(){
    try{
      getLogger().info("The Plugin Has Been Enabled!");
      getServer().getPluginManager().registerEvents(this, this);

      File configFile = new File(getDataFolder(), "config.yml");
      if(!configFile.exists()){
        saveDefaultConfig();
      }
      convertOfflineVoteList();
      loadSettings();

      // PlugMan などで読み込み直したときは、オンラインの人にログインのイベントが来ないので、ここでログイン時と同じ処理を行う
      Map<Player, Long> totals = takeOfflineVotes(getServer().getOnlinePlayers());
      for (Map.Entry<Player, Long> e : totals.entrySet()) {
        scheduleJoinGift(e.getKey(), e.getValue());
      }
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void onVotifierEvent(VotifierEvent event) {
    try {
      FileConfiguration config = getConfig();
      Vote vote = event.getVote();

      String userName = vote.getUsername();
      if(!isValidUserName(userName, config.getString("bedrock-prefix"))) {
        getLogger().warning("Invalid username. (" + userName + ")");
        return;
      }

      String serviceName = vote.getServiceName();
      String serviceSha256 = getSha256(serviceName);
      if(serviceSha256 == null) {
        getLogger().warning("Invalid service name. (" + serviceName + ")");
        return;
      }

      String msg = config.getString("broadcast-message");
      msg = msg.replace("%name%", userName);
      msg = msg.replace("%service%", serviceName);
      for(Player p : Bukkit.getOnlinePlayers()) {
        p.sendMessage(colorize(msg));
      }
      Player p = getServer().getPlayerExact(userName);
      if (p != null) {
        // その場では実行せず、1 回分を予定に足す。ログイン後に遅らせている途中なら、その予定に足す(5 秒後からまとめて渡す)
        GiftJob delayed = delayedJoins.get(p.getUniqueId());
        if (delayed != null) {
          delayed.voteSets++;
        } else {
          GiftJob job = new GiftJob(p.getUniqueId(), p.getName());
          job.voteSets = 1;
          enqueue(job);
        }
      } else {
        addOfflineVote(userName, serviceSha256, 1);
        saveConfig();
      }
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void onJoin(PlayerJoinEvent event) {
    try {
      Player p = event.getPlayer();
      Long total = takeOfflineVotes(Collections.singletonList(p)).get(p);
      if (total != null) {
        scheduleJoinGift(p, total);
      }
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  @EventHandler
  public void onQuit(PlayerQuitEvent event) {
    try {
      UUID uuid = event.getPlayer().getUniqueId();
      // 遅らせている途中か待ち行列から取り除けた場合だけ、まだ始めていない回数を offline-vote-list に戻す
      GiftJob job = delayedJoins.remove(uuid);
      if (job != null) {
        job.delayTask.cancel();
      } else {
        job = queue.remove(uuid);
      }
      if (job != null && requeue(job)) {
        saveConfig();
      }
      if (queue.isEmpty()) {
        stopQueueTask();
      }
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  @Override
  public void onDisable(){
    try {
      // 自分が開始したタスクをすべて取り消し、まだ始めていない回数を全員分戻してから、1 回だけ保存する
      stopQueueTask();
      boolean changed = false;
      for (GiftJob job : delayedJoins.values()) {
        job.delayTask.cancel();
        changed |= requeue(job);
      }
      delayedJoins.clear();
      for (GiftJob job : queue.values()) {
        changed |= requeue(job);
      }
      queue.clear();
      if (changed) {
        saveConfig();
      }
      getLogger().info("The Plugin Has Been Disabled!");
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  // join-gift-delay-ticks・gift-command-interval-ticks・offline-vote-start-message-seconds を読み込む。範囲外なら警告を出して既定値を使う
  private void loadSettings() {
    joinGiftDelayTicks = (int) readNumberSetting("join-gift-delay-ticks", 0, true, DEFAULT_JOIN_GIFT_DELAY_TICKS);
    giftCommandIntervalTicks = (int) readNumberSetting("gift-command-interval-ticks", 1, true, DEFAULT_GIFT_COMMAND_INTERVAL_TICKS);
    offlineVoteStartMessageSeconds = readNumberSetting("offline-vote-start-message-seconds", 0, false, DEFAULT_OFFLINE_VOTE_START_MESSAGE_SECONDS);
  }

  private double readNumberSetting(String path, double min, boolean integer, double defaultValue) {
    // 既定値を渡さずに取得する(jar 内の config.yml の既定値が使われるように)
    Object value = getConfig().get(path);
    if (value instanceof Number) {
      double d = ((Number) value).doubleValue();
      boolean valid = d >= min && (!integer || (d == Math.floor(d) && d <= Integer.MAX_VALUE));
      if (valid) {
        return d;
      }
    }
    getLogger().warning("Invalid " + path + ". (" + value + ") Using default value " + (integer ? String.valueOf((long) defaultValue) : String.valueOf(defaultValue)) + ".");
    return defaultValue;
  }

  // offline-vote-list から、指定したプレイヤーの行(名前の大文字と小文字は区別しない)を取り除き、プレイヤーごとの回数の合計を返す。
  // 途中で例外が起きても二重に渡さないよう、渡す前に記録を消して保存する(保存は 1 回だけ)。合計が 0 の人は含めない
  private Map<Player, Long> takeOfflineVotes(Collection<? extends Player> players) {
    Map<Player, Long> totals = new LinkedHashMap<Player, Long>();
    if (players.isEmpty()) {
      return totals;
    }
    FileConfiguration config = getConfig();

    String userName;
    String[] cols;
    List<String> list = config.getStringList("offline-vote-list");
    List<String> newList = new ArrayList<String>();
    for (String line : list) {
      cols = line.split(",");
      if( cols.length != 3) {
        continue;
      }
      userName = cols[0];

      // Minecraft の名前は大文字と小文字を区別しないので、投票サイトで入力された表記の違いは無視する
      Player owner = null;
      for (Player p : players) {
        if(userName.equalsIgnoreCase(p.getName())) {
          owner = p;
          break;
        }
      }
      if(owner == null) {
        newList.add(line);
        continue;
      }

      totals.merge(owner, (long) parseCount(cols[2]), Long::sum);
    }

    if (list.size() != newList.size()) {
      config.set("offline-vote-list", newList);
      saveConfig();
    }
    totals.values().removeIf(total -> total <= 0);
    return totals;
  }

  // ログイン時の分の予定を作り、join-gift-delay-ticks 後に待ち行列に入れる
  private void scheduleJoinGift(Player p, long total) {
    FileConfiguration config = getConfig();

    // vote-command-list は最大 vote-command-list-loop-limit 回(負なら制限なし)実行し、残りの回数分は vote-command-list-remaining でまとめて渡す
    int loopLimit = config.getInt("vote-command-list-loop-limit");
    GiftJob job = new GiftJob(p.getUniqueId(), p.getName());
    job.loginSets = loopLimit < 0 ? total : Math.min(total, loopLimit);
    job.remainingVotes = total - job.loginSets;

    // 渡し終わるまでの見込みの時間が offline-vote-start-message-seconds 以上なら、すぐに開始のメッセージを送る
    long commandCount = multiplySaturated(job.loginSets, config.getStringList("vote-command-list").size());
    if (job.remainingVotes > 0) {
      commandCount += config.getStringList("vote-command-list-remaining").size();
    }
    double seconds = (double) commandCount * giftCommandIntervalTicks / 20;
    String startMessage = config.getString("offline-vote-start-message");
    if (seconds >= offlineVoteStartMessageSeconds && startMessage != null && !startMessage.isEmpty()) {
      p.sendMessage(colorize(startMessage));
    }

    UUID uuid = p.getUniqueId();
    GiftJob delayed = delayedJoins.get(uuid);
    if (delayed != null) {
      delayed.merge(job);
      return;
    }
    if (queue.containsKey(uuid)) {
      enqueue(job);
      return;
    }
    job.delayTask = getServer().getScheduler().runTaskLater(this, () -> onJoinDelayEnd(uuid), joinGiftDelayTicks);
    delayedJoins.put(uuid, job);
  }

  // 遅らせた時間が来たとき。遅らせている予定から取り除けた場合だけ、待ち行列に入れる
  private void onJoinDelayEnd(UUID uuid) {
    try {
      GiftJob job = delayedJoins.remove(uuid);
      if (job == null) {
        return;
      }
      job.delayTask = null;
      enqueue(job);
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  // 待ち行列に入れる。同じプレイヤーの予定があれば回数を足す。タスクが止まっていれば開始する
  private void enqueue(GiftJob job) {
    GiftJob cur = queue.get(job.uuid);
    if (cur != null) {
      cur.merge(job);
    } else {
      queue.put(job.uuid, job);
    }
    if (queueTask == null) {
      queueTask = getServer().getScheduler().runTaskTimer(this, this::runOneCommand, giftCommandIntervalTicks, giftCommandIntervalTicks);
    }
  }

  private void stopQueueTask() {
    if (queueTask != null) {
      queueTask.cancel();
      queueTask = null;
    }
  }

  // gift-command-interval-ticks ごとに呼ばれ、先頭の人の予定からコマンドを 1 つだけ実行する
  private void runOneCommand() {
    try {
      if (queue.isEmpty()) {
        stopQueueTask();
        return;
      }
      GiftJob job = queue.values().iterator().next();
      Player p = getServer().getPlayer(job.uuid);
      if (p == null) {
        // オフラインなら、待ち行列から取り除いてから残りを戻す
        queue.remove(job.uuid);
        if (requeue(job)) {
          saveConfig();
        }
      } else {
        try {
          String cmd = nextCommand(job, p);
          if (cmd != null) {
            getServer().dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%name%", p.getName()));
          }
        } finally {
          if (job.isDone()) {
            queue.remove(job.uuid);
            sendFinishMessage(job, p);
          }
        }
      }
      if (queue.isEmpty()) {
        stopQueueTask();
      }
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  // 次に実行するコマンドを返す(無ければ null)。新しい 1 回分を始めるときだけ、インベントリの確認と回数の管理を行う。
  // 渡す順番は、ログイン時の分(vote-command-list → vote-command-list-remaining)、投票時の分
  private String nextCommand(GiftJob job, Player p) {
    FileConfiguration config = getConfig();
    while (job.currentCommands.isEmpty()) {
      if (job.loginSets > 0) {
        // インベントリが一杯なら、1 回分だけは通常どおり渡し(あふれた分は足元に落ちる)、残りのログイン時の分はまとめて渡す
        boolean full = p.getInventory().firstEmpty() == -1;
        job.loginSets--;
        job.gaveLogin = true;
        job.currentCommands.addAll(config.getStringList("vote-command-list"));
        if (full) {
          job.remainingVotes += job.loginSets;
          job.loginSets = 0;
        }
      } else if (job.remainingVotes > 0) {
        // %count_amount%(amount-unit × 残りの回数。count-amount-limit が上限、負なら制限なし)に置き換えて 1 回だけ実行する
        long countAmount = multiplySaturated(config.getLong("amount-unit"), job.remainingVotes);
        long countAmountLimit = config.getLong("count-amount-limit");
        if(countAmountLimit >= 0) {
          countAmount = Math.min(countAmount, countAmountLimit);
        }
        job.remainingVotes = 0;
        job.gaveLogin = true;
        for (String cmd : config.getStringList("vote-command-list-remaining")) {
          job.currentCommands.add(cmd.replace("%count_amount%", String.valueOf(countAmount)));
        }
      } else if (job.voteSets > 0) {
        // 投票時の分は、インベントリが一杯でも 1 回分ずつ実行する
        job.voteSets--;
        job.gaveVote = true;
        job.currentCommands.addAll(config.getStringList("vote-command-list"));
      } else {
        return null;
      }
    }
    return job.currentCommands.poll();
  }

  // 渡し終わったときのメッセージ。ログイン時の分・投票時の分それぞれ 1 回だけ送る
  private void sendFinishMessage(GiftJob job, Player p) {
    FileConfiguration config = getConfig();
    if (job.gaveLogin) {
      p.sendMessage(colorize(config.getString("offline-vote-message")));
    }
    if (job.gaveVote) {
      p.sendMessage(colorize(config.getString("vote-message")));
    }
  }

  // まだ始めていない回数を offline-vote-list に戻す(保存は呼び出し側で行う)。戻す回数があれば true
  private boolean requeue(GiftJob job) {
    long count = job.notStartedCount();
    if (count <= 0) {
      return false;
    }
    addOfflineVote(job.name, getSha256(REQUEUE_SERVICE_NAME), count);
    return true;
  }

  // offline-vote-list に回数を足す(保存は呼び出し側で行う)
  private void addOfflineVote(String userName, String serviceSha256, long count) {
    FileConfiguration config = getConfig();
    int offlineVoteLimitRows = config.getInt("offline-vote-limit-rows");
    List<String> list = config.getStringList("offline-vote-list");
    // 同じ人・同じ投票サイトの行があれば回数を足し、無ければ追加する
    String key = String.format("%s,%s,", userName, serviceSha256);
    boolean found = false;
    for (int i = 0; i < list.size(); i++) {
      String line = list.get(i);
      if(line.startsWith(key) && line.split(",").length == 3) {
        list.set(i, key + Math.min(parseCount(line.split(",")[2]) + count, Integer.MAX_VALUE));
        found = true;
        break;
      }
    }
    if(!found) {
      list.add(key + Math.min(count, Integer.MAX_VALUE));
      Collections.sort(list);
    }
    if(list.size() <= offlineVoteLimitRows) {
      config.set("offline-vote-list", list);
    } else {
      config.set("offline-vote-list", list.subList(list.size() - offlineVoteLimitRows, list.size()));
    }
    config.set("offline-vote-limit-rows", offlineVoteLimitRows);
  }

  // offline-vote-list の旧形式(ユーザー名,SHA-256)の行を、回数 1 の新形式(ユーザー名,SHA-256,回数)に変換する。
  // 変換済みのマーク(offline-vote-list-version)は jar 内の config.yml に入れないこと(既定値が読まれて変換が飛ばされるため)
  private void convertOfflineVoteList() {
    FileConfiguration config = getConfig();
    if(config.getInt("offline-vote-list-version") >= 2) {
      return;
    }
    List<String> list = config.getStringList("offline-vote-list");
    List<String> newList = new ArrayList<String>();
    int converted = 0;
    for (String line : list) {
      if(line.split(",").length == 2) {
        newList.add(line + ",1");
        converted++;
      } else {
        newList.add(line);
      }
    }
    config.set("offline-vote-list", newList);
    config.set("offline-vote-list-version", 2);
    saveConfig();
    getLogger().info("Converted offline-vote-list to version 2. (" + converted + " rows)");
  }

  // 掛け算が long の範囲を超える場合は Long.MAX_VALUE にする
  private static long multiplySaturated(long a, long b) {
    try {
      return Math.multiplyExact(a, b);
    } catch (ArithmeticException e) {
      return Long.MAX_VALUE;
    }
  }

  // 回数の文字列を数値にする。数値でなければ 0
  private static int parseCount(String str) {
    try {
      return Math.max(Integer.parseInt(str.trim()), 0);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  // Java 版の名前か、統合版の名前(Floodgate のプレフィックス + 英数字と _。全体で 16 文字以内)なら true
  private static boolean isValidUserName(String userName, String bedrockPrefix) {
    if(JAVA_NAME.matcher(userName).matches()) {
      return true;
    }
    if(bedrockPrefix == null || bedrockPrefix.isEmpty() || userName.length() > 16 || !userName.startsWith(bedrockPrefix)) {
      return false;
    }
    return BEDROCK_NAME_BODY.matcher(userName.substring(bedrockPrefix.length())).matches();
  }

  private static String colorize(String str) {
    return ChatColor.translateAlternateColorCodes('&', str);
  }

  private static String getSha256(String str) {
    String ret = null;
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.reset();
      digest.update(str.getBytes("utf8"));
      ret = String.format("%064x", new BigInteger(1, digest.digest()));
    } catch (Exception e) {
      logStackTrace(e);
    }
    return ret;
  }

  private static void logStackTrace(Exception e){
    StringWriter sw = new StringWriter();
    PrintWriter pw = new PrintWriter(sw);
    e.printStackTrace(pw);
    pw.flush();
    Bukkit.getLogger().log(Level.WARNING, sw.toString());
  }
}
