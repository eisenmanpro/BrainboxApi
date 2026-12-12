package com.afrithecus.brainbox.api.contract

import com.afrithecus.brainbox.api.contract.web.ContractAnalyticsPayload
import com.afrithecus.brainbox.api.report.render.ReportCanvas
import com.afrithecus.brainbox.api.report.render.ReportTheme
import org.apache.pdfbox.pdmodel.PDDocument
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Server-side contract exports. The file is rendered from the same analytics
 * payload the detail screen reads, so the download never disagrees with the UI.
 */
@Service
class LearningContractExportService {

    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC)

    fun fileName(analytics: ContractAnalyticsPayload, format: String): String {
        val learner = analytics.learnerName?.takeIf { it.isNotBlank() } ?: "learner"
        val stem = (learner + "-learning-contract").lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "learning-contract" }
        val extension = if (format.equals("csv", ignoreCase = true)) "csv" else "pdf"
        return stem + "." + extension
    }

    fun csv(analytics: ContractAnalyticsPayload): String {
        val rows = mutableListOf<List<String>>()
        rows += listOf(
            "Learner", "Admission number", "Grade", "Class", "Contract", "Term", "Status",
            "Focus subjects", "Focus strands", "Overall score", "Sample size", "Sources",
            "Weak areas", "Commitments completed", "Commitments total", "Start", "End", "Generated",
        )
        rows += listOf(
            analytics.learnerName.orEmpty(),
            "",
            analytics.gradeLevel.orEmpty(),
            analytics.className.orEmpty(),
            analytics.title,
            analytics.term,
            analytics.status,
            analytics.subjects.joinToString("; ") { it.subjectName },
            analytics.strands.joinToString("; ") { it.strandName },
            analytics.overallScore?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "No evidence",
            analytics.sampleSize.toString(),
            analytics.sources.joinToString("; ") { it.label + " (" + it.count + ")" },
            analytics.weakAreas.joinToString("; ") { it.strandName },
            analytics.commitments.completed.toString(),
            analytics.commitments.total.toString(),
            analytics.from?.let { dateFormat.format(Instant.ofEpochMilli(it)) }.orEmpty(),
            analytics.to?.let { dateFormat.format(Instant.ofEpochMilli(it)) }.orEmpty(),
            dateFormat.format(Instant.ofEpochMilli(analytics.generatedAt)),
        )
        rows += listOf("", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "")
        rows += listOf("Evidence source", "Title", "Date", "Subject", "Strand", "Score", "Raw", "Max")
        analytics.evidence.forEach { row ->
            rows += listOf<String>(
                row.sourceLabel,
                row.title,
                dateFormat.format(Instant.ofEpochMilli(row.date)),
                row.subject.orEmpty(),
                row.strandName.orEmpty(),
                String.format(Locale.ROOT, "%.2f", row.score),
                row.rawScore?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty(),
                row.maxScore?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty(),
            )
        }
        return rows.joinToString("\r\n") { line -> line.joinToString(",") { cell(it) } }
    }

    fun pdf(analytics: ContractAnalyticsPayload): ByteArray {
        return PDDocument().use { document ->
            document.documentInformation.title = "Learning contract - " + (analytics.learnerName ?: "learner")
            val theme = ReportTheme(document)
            ReportCanvas(document, theme, 595.28f, 841.89f).use { canvas ->
                draw(canvas, theme, analytics)
            }
            val out = ByteArrayOutputStream()
            document.save(out)
            out.toByteArray()
        }
    }

    private fun draw(canvas: ReportCanvas, theme: ReportTheme, data: ContractAnalyticsPayload) {
        canvas.fillRect(0f, canvas.top(104f), canvas.width, 104f, ReportTheme.NAVY)
        canvas.text("LEARNING CONTRACT", 44f, canvas.top(38f), theme.sansBold, 9f, ReportTheme.TEAL2)
        canvas.text(data.title.ifBlank { "Learning support plan" }, 44f, canvas.top(62f), theme.serifBold, 20f, ReportTheme.PAPER)
        canvas.text(
            (data.learnerName ?: "Learner") + "  |  " + (data.gradeLevel ?: "") + "  |  " + (data.className ?: ""),
            44f,
            canvas.top(84f),
            theme.sans,
            10f,
            ReportTheme.MIST,
        )
        canvas.text(
            prettyTerm(data.term) + "  |  " + (data.from?.let { dateFormat.format(Instant.ofEpochMilli(it)) } ?: "")
                + " to " + (data.to?.let { dateFormat.format(Instant.ofEpochMilli(it)) } ?: ""),
            44f,
            canvas.top(98f),
            theme.sans,
            8f,
            ReportTheme.MIST_2,
        )

        var y = 138f
        canvas.text("EVIDENCE SUMMARY", 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.TEAL_DARK)
        y += 14f
        if (!data.hasEvidence) {
            canvas.fillRect(44f, canvas.top(y + 52f), canvas.width - 88f, 52f, ReportTheme.AMBER_SOFT)
            canvas.text(
                "No tagged evidence yet. Tag homework, exams, gradebook assessments or feedback with a CBC strand.",
                56f,
                canvas.top(y + 22f),
                theme.sans,
                9f,
                ReportTheme.AMBER,
            )
            canvas.text(
                "This is an explicit empty state, not a score of zero.",
                56f,
                canvas.top(y + 38f),
                theme.sans,
                8f,
                ReportTheme.MUTED,
            )
            y += 68f
        } else {
            canvas.fillRect(44f, canvas.top(y + 54f), 150f, 54f, ReportTheme.MINT)
            canvas.text("OVERALL", 56f, canvas.top(y + 16f), theme.sansBold, 7f, ReportTheme.TEAL_DARK)
            canvas.text(
                String.format(Locale.ROOT, "%.1f", data.overallScore ?: 0.0) + "%",
                56f,
                canvas.top(y + 42f),
                theme.serifBold,
                22f,
                ReportTheme.NAVY,
            )
            canvas.text(data.sampleSize.toString() + " evidence points", 56f, canvas.top(y + 54f), theme.sans, 7f, ReportTheme.MUTED)

            val sourceText = data.sources.joinToString("  |  ") { it.label + " " + it.count }
            canvas.text("SOURCES", 210f, canvas.top(y + 16f), theme.sansBold, 7f, ReportTheme.TEAL_DARK)
            canvas.wrap(sourceText, theme.sans, 9f, 330f).take(3).forEachIndexed { index, line ->
                canvas.text(line, 210f, canvas.top(y + 32f + index * 13f), theme.sans, 9f, ReportTheme.INK)
            }
            y += 68f
        }

        if (data.trend.isNotEmpty()) {
            canvas.text("TREND", 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.TEAL_DARK)
            y += 14f
            val points = data.trend.takeLast(12)
            val chartWidth = canvas.width - 96f
            val barWidth = chartWidth / points.size.coerceAtLeast(1)
            points.forEachIndexed { index, point ->
                val score = point.averageScore ?: 0.0
                val height = (score.coerceIn(0.0, 100.0) / 100.0 * 54.0).toFloat()
                val x = 44f + index * barWidth
                canvas.fillRect(x + 2f, canvas.top(y + 54f), barWidth - 6f, height, ReportTheme.TEAL)
                canvas.textC(
                    (point.averageScore?.let { Math.round(it).toString() } ?: "-"),
                    x + barWidth / 2f,
                    canvas.top(y + 64f),
                    theme.sans,
                    6f,
                    ReportTheme.MUTED,
                )
            }
            y += 74f
        }

        if (data.strands.isNotEmpty()) {
            canvas.text("STRAND BREAKDOWN", 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.TEAL_DARK)
            y += 16f
            data.strands.take(10).forEach { strand ->
                canvas.text(strand.strandName, 44f, canvas.top(y + 10f), theme.sans, 9f, ReportTheme.INK)
                canvas.text(strand.subject.orEmpty(), 270f, canvas.top(y + 10f), theme.sans, 8f, ReportTheme.MUTED)
                val value = strand.averageScore ?: 0.0
                canvas.fillRect(390f, canvas.top(y + 12f), 90f, 7f, ReportTheme.LINE)
                canvas.fillRect(390f, canvas.top(y + 12f), (value.coerceIn(0.0, 100.0) / 100.0 * 90.0).toFloat(), 7f, if (strand.isWeak) ReportTheme.RED else ReportTheme.TEAL)
                canvas.textR(
                    strand.averageScore?.let { String.format(Locale.ROOT, "%.1f%%", it) } ?: "-",
                    canvas.width - 44f,
                    canvas.top(y + 12f),
                    theme.sansBold,
                    8f,
                    if (strand.isWeak) ReportTheme.RED else ReportTheme.INK,
                )
                y += 20f
            }
            y += 8f
        }

        if (data.weakAreas.isNotEmpty()) {
            canvas.text("FOCUS NEXT", 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.RED)
            y += 14f
            canvas.wrap(
                data.weakAreas.take(4).joinToString("  |  ") { it.strandName + " (" + it.strandCode + ")" },
                theme.sans,
                9f,
                canvas.width - 88f,
            ).take(2).forEachIndexed { index, line ->
                canvas.text(line, 44f, canvas.top(y + index * 12f), theme.sans, 9f, ReportTheme.INK)
            }
            y += 30f
        }

        if (data.evidence.isNotEmpty()) {
            canvas.text("RECENT EVIDENCE", 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.TEAL_DARK)
            y += 14f
            data.evidence.take(8).forEach { row ->
                canvas.text(row.sourceLabel, 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.NAVY)
                canvas.text(row.title, 120f, canvas.top(y), theme.sans, 8f, ReportTheme.INK)
                canvas.text(row.strandName, 360f, canvas.top(y), theme.sans, 7f, ReportTheme.MUTED)
                canvas.textR(String.format(Locale.ROOT, "%.1f", row.score), canvas.width - 44f, canvas.top(y), theme.sansBold, 8f, ReportTheme.INK)
                y += 12f
            }
        }

        val footerY = canvas.height - 30f
        canvas.text(
            "Generated " + dateFormat.format(Instant.ofEpochMilli(data.generatedAt)) + "  |  BrainBox learning contracts",
            44f,
            footerY,
            theme.sans,
            7f,
            ReportTheme.MUTED,
        )
    }

    private fun prettyTerm(term: String): String {
        val match = Regex("(?i)^TERM_(\\d)$").find(term.trim()) ?: return term
        return "Term " + match.groupValues[1]
    }

    private fun cell(raw: String?): String {
        val value = raw.orEmpty()
        val guarded = if (value.isNotEmpty() && value.first() in charArrayOf('=', '+', '-', '@')) "'" + value else value
        return if (guarded.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + guarded.replace("\"", "\"\"") + "\""
        } else {
            guarded
        }
    }
}
