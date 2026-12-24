package com.example.treefarm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Config {
    // Bán cây: nếu server dùng lệnh bán thẳng, đặt sellCommand = "sell all" và sellSteps = []
    public String sellCommand = "sell";
    public List<String> sellSteps = new ArrayList<>(List.of("@dump"));
    public int sellAtLogs = 256;

    // Mua rìu / chai EXP: phải tự điền theo GUI của server (xem HUONG_DAN.md)
    public String axeCommand = "";
    public List<String> axeSteps = new ArrayList<>();
    public String xpCommand = "";
    public List<String> xpSteps = new ArrayList<>();
    public int repairBelow = 150;

    public String rtpCommand = "rtp";
    public List<String> rtpSteps = new ArrayList<>();
    public int searchRadius = 24;

    public String payTarget = "";          // để trống = không pay
    public int payPercent = 100;
    public long payMax = 1_000_000;
    public List<String> paySteps = new ArrayList<>();
    // Neo ở đầu dòng (^) để người khác không giả tin nhắn bán trong chat
    public String sellRegex = "^(?:You (?:have )?sold|Bạn đã bán|\\+).*?\\$([\\d.,]+[kKmMbB]?)";

    public int eatAtFood = 14;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static Config load() throws IOException {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("treefarm.json");
        if (Files.exists(path)) return GSON.fromJson(Files.readString(path), Config.class);
        Config config = new Config();
        Files.writeString(path, GSON.toJson(config));
        return config;
    }
}
