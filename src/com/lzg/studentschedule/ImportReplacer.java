package com.lzg.studentschedule;

import java.util.ArrayList;
import java.util.List;

/**
 * Order guarantee for timetable re-import: new courses are inserted
 * first and old imported courses are deleted only after every insert
 * succeeded. The caller wraps this in a DB transaction, so a failure
 * anywhere rolls back and the old timetable survives untouched.
 * Pure Java (no Android types) so the ordering is unit-testable.
 */
public final class ImportReplacer {
    public interface Ops<T> {
        /** Insert one new course; return its row id, or -1 on failure. */
        long insert(T item);
        /** Delete previously imported courses except the given new ids. */
        int deleteOldImported(List<Long> keepIds);
    }

    public static <T> int replace(List<T> items, Ops<T> ops) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("没有要导入的课程");
        }
        List<Long> newIds = new ArrayList<>();
        for (T item : items) {
            long id = ops.insert(item);
            if (id <= 0) {
                throw new IllegalStateException("课程写入失败");
            }
            newIds.add(id);
        }
        // Only now, with every new row safely in, remove the old import.
        ops.deleteOldImported(newIds);
        return newIds.size();
    }

    /** Append mode: insert every new course, delete nothing. */
    public static <T> int append(List<T> items, Ops<T> ops) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("没有要导入的课程");
        }
        int n = 0;
        for (T item : items) {
            long id = ops.insert(item);
            if (id <= 0) {
                throw new IllegalStateException("课程写入失败");
            }
            n++;
        }
        return n;
    }

    private ImportReplacer() { }
}
