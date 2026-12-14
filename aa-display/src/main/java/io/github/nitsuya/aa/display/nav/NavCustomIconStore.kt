package io.github.nitsuya.aa.display.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream

object NavCustomIconStore {
    private const val TAG = "AADisplay_NavCustomIcon"
    private const val ATLAS_FILE_NAME = "nav_custom_icon_atlas.png"
    private const val MAX_DECODE_DIM = 2048
    private const val MIN_SOURCE_DIM = 16

    private val lock = Any()
    private var cachedStamp: String? = null
    private var cachedCells: List<Bitmap>? = null

    fun atlasFile(context: Context): File {
        return File(context.applicationContext.filesDir, ATLAS_FILE_NAME)
    }

    fun hasCustomAtlas(context: Context): Boolean {
        val file = atlasFile(context)
        return file.exists() && file.length() > 0L
    }

    fun importAtlas(context: Context, uri: Uri): Boolean {
        val appCtx = context.applicationContext
        val resolver = appCtx.contentResolver
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            } ?: return false

            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW < MIN_SOURCE_DIM || srcH < MIN_SOURCE_DIM) {
                Log.w(TAG, "importAtlas rejected small image: ${srcW}x${srcH}")
                return false
            }

            var sampleSize = 1
            while ((srcW / sampleSize) > MAX_DECODE_DIM || (srcH / sampleSize) > MAX_DECODE_DIM) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            } ?: return false

            val normalized = Bitmap.createBitmap(
                NavCustomIconAtlas.ATLAS_SIZE_PX,
                NavCustomIconAtlas.ATLAS_SIZE_PX,
                Bitmap.Config.ARGB_8888,
            )
            try {
                val canvas = Canvas(normalized)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val dst = RectF(
                    0f,
                    0f,
                    NavCustomIconAtlas.ATLAS_SIZE_PX.toFloat(),
                    NavCustomIconAtlas.ATLAS_SIZE_PX.toFloat(),
                )
                canvas.drawBitmap(decoded, null, dst, paint)
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }

            val target = atlasFile(appCtx)
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "$ATLAS_FILE_NAME.tmp")
            try {
                FileOutputStream(temp).use { out ->
                    check(normalized.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        "PNG compress failed"
                    }
                    out.fd.sync()
                }
                if (target.exists() && !temp.renameTo(target)) {
                    target.delete()
                }
                if (temp.exists() && !temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            } finally {
                if (!normalized.isRecycled) normalized.recycle()
                if (temp.exists()) temp.delete()
            }

            synchronized(lock) {
                cachedStamp = null
                cachedCells = null
            }
            true
        }.onFailure { e ->
            Log.w(TAG, "importAtlas failed", e)
        }.getOrDefault(false)
    }

    fun clearAtlas(context: Context) {
        val file = atlasFile(context)
        runCatching {
            if (file.exists()) file.delete()
        }.onFailure { e ->
            Log.w(TAG, "clearAtlas failed", e)
        }
        synchronized(lock) {
            cachedStamp = null
            cachedCells = null
        }
    }

    fun resolveTurnIcon(
        context: Context,
        turnType: NavTurnType,
        turnSide: NavTurnSide,
        targetW: Int,
        targetH: Int,
    ): Bitmap? {
        val cells = loadCells(context) ?: return null
        val cell = NavCustomIconAtlas.cellForTurn(turnType, turnSide)
        val sprite = cells.getOrNull(cell.index) ?: return null
        if (sprite.isRecycled) return null
        if (targetW > 0 && targetH > 0 && (sprite.width != targetW || sprite.height != targetH)) {
            return Bitmap.createScaledBitmap(
                sprite,
                targetW.coerceAtLeast(16),
                targetH.coerceAtLeast(16),
                true,
            )
        }
        return sprite
    }

    private fun loadCells(context: Context): List<Bitmap>? {
        val file = atlasFile(context)
        if (!file.exists() || file.length() <= 0L) {
            synchronized(lock) {
                cachedStamp = null
                cachedCells = null
            }
            return null
        }
        val stamp = "${file.lastModified()}:${file.length()}"
        synchronized(lock) {
            val existing = cachedCells
            if (cachedStamp == stamp && existing != null && existing.all { !it.isRecycled }) {
                return existing
            }
            val decoded = runCatching {
                BitmapFactory.decodeFile(file.absolutePath)
            }.onFailure { e ->
                Log.w(TAG, "decodeFile failed", e)
            }.getOrNull() ?: return null

            val normalized = if (
                decoded.width == NavCustomIconAtlas.ATLAS_SIZE_PX &&
                decoded.height == NavCustomIconAtlas.ATLAS_SIZE_PX
            ) {
                decoded
            } else {
                Bitmap.createScaledBitmap(
                    decoded,
                    NavCustomIconAtlas.ATLAS_SIZE_PX,
                    NavCustomIconAtlas.ATLAS_SIZE_PX,
                    true,
                ).also {
                    if (!decoded.isRecycled) decoded.recycle()
                }
            }

            val cellSize = NavCustomIconAtlas.CELL_SIZE_PX
            val list = ArrayList<Bitmap>(NavCustomIconAtlas.CELL_COUNT)
            try {
                for (row in 0 until NavCustomIconAtlas.GRID_ROWS) {
                    for (col in 0 until NavCustomIconAtlas.GRID_COLS) {
                        list.add(
                            Bitmap.createBitmap(
                                normalized,
                                col * cellSize,
                                row * cellSize,
                                cellSize,
                                cellSize,
                            )
                        )
                    }
                }
            } finally {
                if (!normalized.isRecycled) normalized.recycle()
            }

            cachedStamp = stamp
            cachedCells = list
            return list
        }
    }
}
