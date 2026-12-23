package com.example.cameraxapp

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import android.media.ExifInterface
import android.os.Build
import android.location.Location
import android.content.Context
import android.location.LocationManager
import java.io.File

/**
 * 写真プレビュー表示用アクティビティ
 * 撮影した写真を全画面表示し、保存またはキャンセルを選択できる
 */
class PhotoPreviewActivity : AppCompatActivity() {
    
    companion object {
        private const val TAG = "PhotoPreviewActivity"
        const val EXTRA_PHOTO_URI = "photo_uri"
        const val EXTRA_STAMP_X = "stamp_x"
        const val EXTRA_STAMP_Y = "stamp_y"
        const val EXTRA_STAMP_SCALE = "stamp_scale"
        const val EXTRA_LOCATION_LAT = "location_lat"
        const val EXTRA_LOCATION_LNG = "location_lng"
        const val EXTRA_LOCATION_ALT = "location_alt"
        const val EXTRA_LOCATION_TIME = "location_time"
        const val EXTRA_CAPTURE_TIMESTAMP = "capture_timestamp"
        const val EXTRA_USE_SMALL_SIZE = "use_small_size"
        // 保存時の画像サイズ制限（通常: 長辺1600、短辺1200以内）
        private const val MAX_SAVE_LONG_SIDE = 1600
        private const val MAX_SAVE_SHORT_SIDE = 1200
        // 小さいサイズモード（ブール条件がtrueの時: 長辺1280、短辺960以内）
        private const val MAX_SAVE_LONG_SIDE_SMALL = 1280
        private const val MAX_SAVE_SHORT_SIDE_SMALL = 960
    }
    
    private lateinit var photoImageView: ImageView
    private var photoUri: Uri? = null
    private var stampX: Float = 0f
    private var stampY: Float = 0f
    private var stampScale: Float = 1.0f
    private var locationLat: Double? = null
    private var locationLng: Double? = null
    private var locationAlt: Double? = null
    private var locationTime: Long = 0L
    private var captureTimestamp: Long = 0L
    private var useSmallSize: Boolean = false
    
    // 一時的に合成画像を保持する変数
    private var resultBitmap: Bitmap? = null
    private var originalBitmap: Bitmap? = null
    private var scaledStampBitmap: Bitmap? = null
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_preview)
        // Viewの初期化
        photoImageView = findViewById(R.id.photoImageView)
        photoImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        // Intentからデータを取得
        photoUri = intent.getParcelableExtra(EXTRA_PHOTO_URI)
        stampX = intent.getFloatExtra(EXTRA_STAMP_X, 0f)
        stampY = intent.getFloatExtra(EXTRA_STAMP_Y, 0f)
        stampScale = intent.getFloatExtra(EXTRA_STAMP_SCALE, 1.0f)
        // 位置情報の取得
        if (intent.hasExtra(EXTRA_LOCATION_LAT)) {
            locationLat = intent.getDoubleExtra(EXTRA_LOCATION_LAT, 0.0)
            locationLng = intent.getDoubleExtra(EXTRA_LOCATION_LNG, 0.0)
            locationAlt = intent.getDoubleExtra(EXTRA_LOCATION_ALT, 0.0)
            locationTime = intent.getLongExtra(EXTRA_LOCATION_TIME, 0L)
        }
        
        // 撮影時刻の取得
        captureTimestamp = intent.getLongExtra(EXTRA_CAPTURE_TIMESTAMP, System.currentTimeMillis())
        // 小さいサイズで保存するかのフラグを取得
        useSmallSize = intent.getBooleanExtra(EXTRA_USE_SMALL_SIZE, false)
        // 画面回転時の復元
        var restored = false
        if (savedInstanceState != null) {
            val bytes = savedInstanceState.getByteArray("result_bitmap")
            if (bytes != null) {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                resultBitmap = bitmap
                photoImageView.setImageBitmap(bitmap)
                restored = true
            }
        }
        if (!restored) {
            processAndDisplayPhoto()
        }
        // ボタンのリスナー設定（常に実行）
        findViewById<android.widget.Button>(R.id.saveButton).setOnClickListener {
            savePhoto()
        }
        findViewById<android.widget.Button>(R.id.cancelButton).setOnClickListener {
            cancelPhoto()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        resultBitmap?.let {
            val stream = ByteArrayOutputStream()
            it.compress(Bitmap.CompressFormat.PNG, 100, stream)
            outState.putByteArray("result_bitmap", stream.toByteArray())
        }
    }
    
    /**
     * 写真を処理して表示するメソッド
     */
    private fun processAndDisplayPhoto() {
        try {
            val uri = photoUri ?: return
            val inputStream = contentResolver.openInputStream(uri) ?: return
            val bitmap = BitmapFactory.decodeStream(inputStream)
            inputStream.close()
            photoImageView.setImageBitmap(bitmap)
            this.resultBitmap = bitmap
            this.originalBitmap = bitmap
        } catch (e: Exception) {
            Log.e(TAG, "写真の表示に失敗しました: ${e.message}", e)
            Toast.makeText(this, "写真の表示に失敗しました", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /**
     * Bitmapを回転するユーティリティ関数
     */
    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = android.graphics.Matrix()
        matrix.postRotate(degrees)
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    
    /**
     * Bitmapをリサイズする
     * useSmallSizeフラグに応じて、長辺・短辺の制限を変更
     * @param bitmap リサイズするBitmap
     * @return リサイズ後のBitmap（サイズ制限内の場合は元のBitmapを返す）
     */
    private fun resizeBitmapForSave(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val aspectRatio = width.toFloat() / height.toFloat()
        
        // フラグに応じてサイズ制限を決定
        val maxLongSide = if (useSmallSize) MAX_SAVE_LONG_SIDE_SMALL else MAX_SAVE_LONG_SIDE
        val maxShortSide = if (useSmallSize) MAX_SAVE_SHORT_SIDE_SMALL else MAX_SAVE_SHORT_SIDE
        
        // 長辺と短辺を判定
        val isLandscape = aspectRatio >= 1f
        val longSide = if (isLandscape) width else height
        val shortSide = if (isLandscape) height else width
        
        // 既にサイズ制限内の場合はリサイズ不要
        if (longSide <= maxLongSide && shortSide <= maxShortSide) {
            return bitmap
        }
        
        // リサイズ後のサイズを計算
        val newLongSide: Int
        val newShortSide: Int
        
        // 長辺をmaxLongSideに合わせる場合の短辺
        val shortSideIfLongSideLimited = (maxLongSide / aspectRatio).toInt()
        // 短辺をmaxShortSideに合わせる場合の長辺
        val longSideIfShortSideLimited = (maxShortSide * aspectRatio).toInt()
        
        if (shortSideIfLongSideLimited <= maxShortSide) {
            // 長辺を制限しても短辺が制限内
            newLongSide = maxLongSide
            newShortSide = shortSideIfLongSideLimited
        } else {
            // 短辺を制限する必要がある
            newLongSide = longSideIfShortSideLimited
            newShortSide = maxShortSide
        }
        
        // 偶数に丸める（カメラ/エンコーダの互換性のため）
        val finalWidth = if (isLandscape) {
            ((newLongSide / 2) * 2).coerceAtLeast(2)
        } else {
            ((newShortSide / 2) * 2).coerceAtLeast(2)
        }
        val finalHeight = if (isLandscape) {
            ((newShortSide / 2) * 2).coerceAtLeast(2)
        } else {
            ((newLongSide / 2) * 2).coerceAtLeast(2)
        }
        
        val sizeMode = if (useSmallSize) "小サイズ" else "通常"
        Log.d(TAG, "画像をリサイズ($sizeMode): ${width}x${height} -> ${finalWidth}x${finalHeight}")
        return Bitmap.createScaledBitmap(bitmap, finalWidth, finalHeight, true)
    }
    
    /**
     * 写真を保存するメソッド
     */
    private fun savePhoto() {
        val resultBitmap = this.resultBitmap ?: return
        val uri = photoUri ?: return

        try {
            // 0. 保存前にリサイズ（useSmallSizeに応じて長辺1600/1280、短辺1200/960以内に収める）
            val resizedBitmap = resizeBitmapForSave(resultBitmap)
            val bitmapToSave = if (resizedBitmap !== resultBitmap) {
                // リサイズされた場合は新しいBitmapを使用
                resizedBitmap
            } else {
                // リサイズ不要の場合は元のBitmapを使用（コピーは不要）
                resultBitmap
            }
            
            // 1. 一時ファイルに保存
            val tempFile = File.createTempFile("temp_image", ".jpg", cacheDir)
            FileOutputStream(tempFile).use { fos ->
                bitmapToSave.compress(Bitmap.CompressFormat.JPEG, 100, fos)
            }
            
            // リサイズしたBitmapの場合はリサイクル
            if (bitmapToSave !== resultBitmap) {
                bitmapToSave.recycle()
            }

            // 2. ExifInterfaceでEXIF情報を書き込む
            val exifInterface = ExifInterface(tempFile.absolutePath)
            
            try {
                // 撮影時刻を使用してEXIFに設定（信憑性の高い情報）
                val captureTime = if (captureTimestamp > 0) captureTimestamp else System.currentTimeMillis()
                val dateFormat = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                val dateTimeString = dateFormat.format(captureTime)
                
                exifInterface.setAttribute(ExifInterface.TAG_DATETIME, dateTimeString)
                exifInterface.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
                exifInterface.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
                exifInterface.setAttribute(ExifInterface.TAG_SOFTWARE, "CameraX Stamp App")
                
                // 位置情報がある場合はEXIFに追加
                if (locationLat != null && locationLng != null) {
                    try {
                        val latitudeRef = if (locationLat!! >= 0) "N" else "S"
                        val latitudeValue = convertToExifLatLong(Math.abs(locationLat!!))
                        exifInterface.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, latitudeRef)
                        exifInterface.setAttribute(ExifInterface.TAG_GPS_LATITUDE, latitudeValue)
                        
                        val longitudeRef = if (locationLng!! >= 0) "E" else "W"
                        val longitudeValue = convertToExifLatLong(Math.abs(locationLng!!))
                        exifInterface.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, longitudeRef)
                        exifInterface.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, longitudeValue)
                        
                        if (locationAlt != null) {
                            val altitudeRef = if (locationAlt!! >= 0) "0" else "1"
                            exifInterface.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, altitudeRef)
                            exifInterface.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "${Math.abs(locationAlt!!)}")
                        }
                        
                        if (locationTime > 0) {
                            try {
                                val utcTime = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                                    timeZone = TimeZone.getTimeZone("UTC")
                                }.format(locationTime)
                                exifInterface.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, 
                                    utcTime.substring(0, 10).replace(":", "/"))
                                exifInterface.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, utcTime.substring(11))
                            } catch (e: Exception) {
                                Log.w(TAG, "GPS時刻情報の設定に失敗しました: ${e.message}")
                            }
                        } else if (captureTimestamp > 0) {
                            // 位置情報の時刻がない場合は撮影時刻を使用
                            try {
                                val utcTime = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                                    timeZone = TimeZone.getTimeZone("UTC")
                                }.format(captureTimestamp)
                                exifInterface.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, 
                                    utcTime.substring(0, 10).replace(":", "/"))
                                exifInterface.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, utcTime.substring(11))
                            } catch (e: Exception) {
                                Log.w(TAG, "撮影時刻のGPS時刻情報設定に失敗しました: ${e.message}")
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "位置情報のEXIF設定に失敗しました: ${e.message}")
                    }
                }
                
                exifInterface.saveAttributes()
            } catch (e: Exception) {
                Log.w(TAG, "EXIF情報の設定に失敗しました: ${e.message}")
                // EXIF情報の設定に失敗しても処理を続行
            }

            // 3. contentResolver経由で最終保存先にコピー
            contentResolver.openOutputStream(uri)?.use { outputStream ->
                tempFile.inputStream().use { inputStream ->
                    inputStream.copyTo(outputStream)
                }
            }

            // 4. 一時ファイル削除
            tempFile.delete()

            // Bitmapをリサイクル
            originalBitmap?.recycle()
            scaledStampBitmap?.recycle()
            resultBitmap.recycle()
            
            val locationInfo = if (locationLat != null) "（位置情報あり）" else "（位置情報なし）"
            val captureTimeInfo = if (captureTimestamp > 0) {
                val dateFormat = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN)
                "撮影時刻: ${dateFormat.format(captureTimestamp)}"
            } else "撮影時刻: 不明"
            
            val msg = "EXIF情報付きスタンプ写真を保存しました${locationInfo}: ${uri}"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            Log.d(TAG, "$msg - $captureTimeInfo")
            
            // 位置情報を表示
            showLocationInfo()
            
            // アクティビティを終了
            finish()
            
        } catch (e: Exception) {
            Log.e(TAG, "保存処理に失敗しました: ${e.message}", e)
            Toast.makeText(this, "保存処理に失敗しました", Toast.LENGTH_SHORT).show()
        }
    }
    
    /**
     * 写真の保存をキャンセルするメソッド
     */
    private fun cancelPhoto() {
        // Bitmapをリサイクル
        resultBitmap?.recycle()
        scaledStampBitmap?.recycle()
        originalBitmap?.recycle()
        
        // アクティビティを終了
        finish()
    }
    
    /**
     * Uriからファイルパスを取得するメソッド
     */
    private fun getFilePathFromUri(uri: Uri): String? {
        try {
            val cursor = contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val columnIndex = it.getColumnIndex(android.provider.MediaStore.Images.Media.DATA)
                    if (columnIndex >= 0) {
                        return it.getString(columnIndex)
                    }
                }
            }
            
            val inputStream = contentResolver.openInputStream(uri) ?: return null
            val tempFile = File(cacheDir, "temp_image.jpg")
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            return tempFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "ファイルパスの取得に失敗しました: ${e.message}", e)
            return null
        }
    }
    
    /**
     * 緯度・経度をEXIF形式の文字列に変換するメソッド
     */
    private fun convertToExifLatLong(value: Double): String {
        val degrees = value.toInt()
        val minutes = ((value - degrees) * 60.0).toInt()
        val seconds = ((value - degrees) * 60.0 - minutes) * 60.0
        
        return "$degrees/1,$minutes/1,${seconds.toInt()}/1"
    }
    
    /**
     * 位置情報を表示するメソッド
     */
    private fun showLocationInfo() {
        if (locationLat != null && locationLng != null) {
            val latitude = locationLat!!
            val longitude = locationLng!!
            
            val locationInfo = "位置情報: 緯度 ${latitude}, 経度 ${longitude}"
            
            AlertDialog.Builder(this)
                .setTitle("撮影位置情報")
                .setMessage(locationInfo)
                .setPositiveButton("地図で見る") { _, _ ->
                    val uri = Uri.parse("geo:${latitude},${longitude}?q=${latitude},${longitude}")
                    val mapIntent = Intent(Intent.ACTION_VIEW, uri)
                    if (mapIntent.resolveActivity(packageManager) != null) {
                        startActivity(mapIntent)
                    } else {
                        Toast.makeText(this, "地図アプリが見つかりません", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("閉じる", null)
                .show()
        } else {
            Toast.makeText(this, "位置情報がありません", Toast.LENGTH_SHORT).show()
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        // Bitmapをリサイクル
        resultBitmap?.recycle()
        scaledStampBitmap?.recycle()
        originalBitmap?.recycle()
    }
} 