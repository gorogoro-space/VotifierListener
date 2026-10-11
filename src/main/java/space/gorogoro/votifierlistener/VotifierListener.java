package space.gorogoro.votifierlistener;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
import org.bukkit.plugin.java.JavaPlugin;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.model.VotifierEvent;

public class VotifierListener extends JavaPlugin implements Listener{

  private static final Pattern JAVA_NAME = Pattern.compile("^[_a-zA-Z0-9]{3,16}$");
  private static final Pattern BEDROCK_NAME_BODY = Pattern.compile("^[_a-zA-Z0-9]+$");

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
        sendGift(p, config.getStringList("vote-command-list"));
        p.sendMessage(colorize(config.getString("vote-message")));
      } else {
        int offlineVoteLimitRows = config.getInt("offline-vote-limit-rows");
        List<String> list = config.getStringList("offline-vote-list");
        // 同じ人・同じ投票サイトの行があれば回数を +1 し、無ければ回数 1 の行を追加する
        String key = String.format("%s,%s,", userName, serviceSha256);
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
          String line = list.get(i);
          if(line.startsWith(key) && line.split(",").length == 3) {
            list.set(i, key + (parseCount(line.split(",")[2]) + 1));
            found = true;
            break;
          }
        }
        if(!found) {
          list.add(key + 1);
          Collections.sort(list);
        }
        if(list.size() <= offlineVoteLimitRows) {
          config.set("offline-vote-list", list);
        } else {
          config.set("offline-vote-list", list.subList(list.size() - offlineVoteLimitRows, list.size()));
        }
        config.set("offline-vote-limit-rows", offlineVoteLimitRows);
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
      FileConfiguration config = getConfig();

      String userName;
      String[] cols;
      List<String> list = config.getStringList("offline-vote-list");
      List<String> newList = new ArrayList<String>();
      long total = 0;
      for (String line : list) {
        cols = line.split(",");
        if( cols.length != 3) {
          continue;
        }
        userName = cols[0];

        // Minecraft の名前は大文字と小文字を区別しないので、投票サイトで入力された表記の違いは無視する
        if(!userName.equalsIgnoreCase(p.getName())) {
          newList.add(line);
          continue;
        }

        total += parseCount(cols[2]);
      }

      // 途中で例外が起きても二重に渡さないよう、先に記録を消して保存してから渡す
      if (list.size() != newList.size()) {
        config.set("offline-vote-list", newList);
        saveConfig();
      }

      // vote-command-list は最大 vote-command-list-loop-limit 回(負なら制限なし)実行する。
      // インベントリが一杯になったら、1 回分だけは通常どおり渡し(あふれた分は足元に落ちる)、そこで打ち切る
      int loopLimit = config.getInt("vote-command-list-loop-limit");
      List<String> commands = config.getStringList("vote-command-list");
      long executed = 0;
      while (executed < total && (loopLimit < 0 || executed < loopLimit)) {
        boolean full = p.getInventory().firstEmpty() == -1;
        sendGift(p, commands);
        executed++;
        if(full) {
          break;
        }
      }

      // 残りの回数分は %count_amount%(amount-unit × 残りの回数。count-amount-limit が上限、負なら制限なし)に置き換えて 1 回だけ実行する
      long remaining = total - executed;
      if (remaining > 0) {
        long countAmount = multiplySaturated(config.getLong("amount-unit"), remaining);
        long countAmountLimit = config.getLong("count-amount-limit");
        if(countAmountLimit >= 0) {
          countAmount = Math.min(countAmount, countAmountLimit);
        }
        List<String> remainingCommands = new ArrayList<String>();
        for (String cmd : config.getStringList("vote-command-list-remaining")) {
          remainingCommands.add(cmd.replace("%count_amount%", String.valueOf(countAmount)));
        }
        sendGift(p, remainingCommands);
      }

      if (total > 0) {
        p.sendMessage(colorize(config.getString("offline-vote-message")));
      }

    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  @Override
  public void onDisable(){
    try {
      getLogger().info("The Plugin Has Been Disabled!");
    } catch (Exception e) {
      logStackTrace(e);
    }
  }

  private void sendGift(Player p, List<String> commands) {
    for (String cmd : commands) {
      cmd = cmd.replace("%name%", p.getName());
      getServer().dispatchCommand(Bukkit.getConsoleSender(), cmd);
    }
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
