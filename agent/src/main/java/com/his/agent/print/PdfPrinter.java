package com.his.agent.print;

import com.his.agent.http.ApiError;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.printing.PDFPrintable;
import org.apache.pdfbox.printing.Scaling;

import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import java.awt.print.Book;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.PrinterException;
import java.awt.print.PrinterJob;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 把 PDF 发送到打印机（不弹对话框）。每页按 PDF 页面尺寸 1:1 输出、零边距，适合标签、腕带等小纸张。
 * 内置虚拟打印机 {@value #VIRTUAL}：把 PDF 保存到本机目录，用于测试和没有打印机的电脑。
 */
public class PdfPrinter {
    public static final String VIRTUAL = "HIS-PDF";

    public record PrinterInfo(String name, boolean isDefault, boolean virtual) {}

    public record Printed(int pages, String file) {}

    public List<PrinterInfo> list() {
        List<PrinterInfo> out = new ArrayList<>();
        PrintService def = PrintServiceLookup.lookupDefaultPrintService();
        for (PrintService s : PrintServiceLookup.lookupPrintServices(null, null))
            out.add(new PrinterInfo(s.getName(), def != null && def.getName().equals(s.getName()), false));
        out.add(new PrinterInfo(VIRTUAL, false, true));
        return out;
    }

    public boolean exists(String name) { return list().stream().anyMatch(p -> p.name().equals(name)); }

    private static Optional<PrintService> service(String name) {
        return Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null)).filter(s -> s.getName().equals(name)).findFirst();
    }

    public Printed print(Path pdf, String printer, int copies, String title, Path outDir) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            int pages = doc.getNumberOfPages();
            if (VIRTUAL.equals(printer)) return new Printed(pages, saveCopy(pdf, title, outDir).toString());
            PrintService ps = service(printer).orElseThrow(() -> new ApiError(409, "PRINTER_NOT_FOUND", "找不到打印机：" + printer));
            PrinterJob job = PrinterJob.getPrinterJob();
            job.setPrintService(ps);
            job.setJobName(title == null || title.isBlank() ? "HIS" : title);
            PDFPrintable printable = new PDFPrintable(doc, Scaling.ACTUAL_SIZE, false, 0, false);
            Book book = new Book();
            for (int i = 0; i < pages; i++) {
                PDRectangle box = doc.getPage(i).getMediaBox();
                Paper paper = new Paper();
                paper.setSize(box.getWidth(), box.getHeight());
                paper.setImageableArea(0, 0, box.getWidth(), box.getHeight());
                PageFormat pf = new PageFormat();
                pf.setPaper(paper);
                book.append(printable, pf);
            }
            job.setPageable(book);
            job.setCopies(Math.max(1, Math.min(copies, 99)));
            job.print();
            return new Printed(pages, null);
        } catch (PrinterException e) {
            throw new ApiError(502, "PRINT_FAILED", "打印失败：" + e.getMessage());
        }
    }

    private static Path saveCopy(Path pdf, String title, Path outDir) throws IOException {
        LocalDateTime now = LocalDateTime.now();
        Path dir = outDir.resolve(now.format(DateTimeFormatter.BASIC_ISO_DATE));
        Files.createDirectories(dir);
        String safe = (title == null ? "print" : title).replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (safe.length() > 40) safe = safe.substring(0, 40);
        Path target = dir.resolve(now.format(DateTimeFormatter.ofPattern("HHmmss-SSS")) + "-" + safe + ".pdf");
        return Files.copy(pdf, target, StandardCopyOption.REPLACE_EXISTING);
    }
}
