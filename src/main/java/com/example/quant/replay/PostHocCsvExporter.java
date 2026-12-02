package com.example.quant.replay;

import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 将 P2 后验评估样本导出为 CSV，供 Python（pandas / vectorbt）离线研究。
 */
public final class PostHocCsvExporter {
    private PostHocCsvExporter() {
    }

    public static void exportSamples(PostHocOpportunityEvaluator.EvaluationReport report, Path outputPath)
            throws IOException {
        if (outputPath.getParent() != null) {
            Files.createDirectories(outputPath.getParent());
        }
        List<Integer> horizons = report.config().horizonsMinutes();
        try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
            StringBuilder header = new StringBuilder(
                    "timestamp,symbol,liquidity_tier,snapshot_rank,volume_24h,change_5m_pct,change_10m_pct,vol_adj_change,entry_price");
            for (int h : horizons) {
                header.append(",long_net_").append(h).append("m_bps");
                header.append(",short_net_").append(h).append("m_bps");
            }
            writer.write(header.toString());
            writer.newLine();

            for (PostHocOpportunityEvaluator.EvaluatedSample sample : report.samples()) {
                PostHocOpportunityEvaluator.SnapshotPoint p = sample.point();
                StringBuilder row = new StringBuilder();
                row.append(p.timestamp()).append(',')
                        .append(p.symbol()).append(',')
                        .append(sample.tier().name()).append(',')
                        .append(p.snapshotRank()).append(',')
                        .append(str(p.volume24h())).append(',')
                        .append(str(p.change5mPct())).append(',')
                        .append(str(p.change10mPct())).append(',')
                        .append(str(p.volAdjustedChange())).append(',')
                        .append(str(p.entryPrice()));
                for (int h : horizons) {
                    row.append(',').append(str(sample.longNetBpsByHorizon().get(h)));
                    row.append(',').append(str(sample.shortNetBpsByHorizon().get(h)));
                }
                writer.write(row.toString());
                writer.newLine();
            }
        }
    }

    private static String str(BigDecimal val) {
        return val == null ? "" : val.stripTrailingZeros().toPlainString();
    }
}
