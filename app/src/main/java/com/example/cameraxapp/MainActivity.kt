package com.example.cameraxapp

import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.ImageCapture
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import android.widget.Toast
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.core.Preview
import androidx.camera.core.CameraSelector
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import android.util.Size
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.PermissionChecker
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Locale
import android.widget.ImageView
import android.widget.FrameLayout
import android.view.View
import android.view.ViewGroup
import java.io.File
import android.view.Gravity
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import android.view.MotionEvent
import android.media.ExifInterface
import java.io.FileOutputStream
import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import java.util.TimeZone
import android.widget.Button
import androidx.camera.view.PreviewView
import androidx.camera.core.Camera
import android.view.ScaleGestureDetector

/** 撮影画像の長辺の最大ピクセル（縦横比を保ったままファイルサイズを抑える） */
private const val MAX_CAPTURE_LONG_SIDE = 1600

/**
 * 輝度リスナーの型エイリアス定義
 * 画像の輝度（明るさ）の値を受け取るコールバック関数の型
 */
typealias LumaListener = (luma: Double) -> Unit

/**
 * メインアクティビティクラス
 * カメラプレビュー、写真撮影、ビデオ録画、スタンプ機能を提供する
 */
class MainActivity : AppCompatActivity() {
    // ViewBindingの代わりに直接Viewを保持
    private lateinit var viewFinder: PreviewView
    private lateinit var imageCaptureButton: Button
    private lateinit var videoCaptureButton: Button
    private lateinit var stampToggleButton: Button
    private lateinit var stampImageView: ImageView
    
    
    // スタンプの位置を保持する変数
    private var stampX: Float = 0f // スタンプのX座標
    private var stampY: Float = 0f // スタンプのY座標
    private var initialX: Float = 0f // ドラッグ開始時のスタンプX座標
    private var initialY: Float = 0f // ドラッグ開始時のスタンプY座標
    private var initialTouchX: Float = 0f // ドラッグ開始時のタッチX座標
    private var initialTouchY: Float = 0f // ドラッグ開始時のタッチY座標
    private var stampScale: Float = 1.0f // スタンプのスケール値
    private var initialScale: Float = 1.0f // ピンチ開始時のスケール値
    private var initialDistance: Float = 0f // ピンチ開始時の指の距離
    private var isStampVisible: Boolean = true // スタンプの表示状態
    
    // 撮影時刻を保持する変数
    private var captureTimestamp: Long = 0L
    
    // 小さいサイズで保存するかどうかのフラグ（true: 1280x960, false: 1600x1200）
    private var useSmallSizeForSave: Boolean = false

    // 写真撮影用のCameraXコンポーネント
    private var imageCapture: ImageCapture? = null

    // ビデオ録画用のCameraXコンポーネント
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    // カメラ操作を実行するためのExecutor
    private lateinit var cameraExecutor: ExecutorService

    // カメラプロバイダーの参照を保持
    private var cameraProvider: ProcessCameraProvider? = null

    // 位置情報関連
    private lateinit var locationManager: LocationManager
    private var currentLocation: Location? = null
    
    // 位置情報のリスナー
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // 位置情報が更新されたら保存
            currentLocation = location
            Log.d(TAG, "位置情報が更新されました: ${location.latitude}, ${location.longitude}")
        }

        
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String, status: Int, extras: Bundle) {}
        
        override fun onProviderEnabled(provider: String) {}
        
        override fun onProviderDisabled(provider: String) {
            // 位置情報が無効になったら通知
            Toast.makeText(baseContext, "位置情報が無効です。設定から位置情報を有効にしてください。", 
                Toast.LENGTH_SHORT).show()
        }
    }

    // 一時的に合成画像を保持する変数
    private var pendingResultBitmap: Bitmap? = null
    private var pendingOriginalBitmap: Bitmap? = null
    private var pendingScaledStampBitmap: Bitmap? = null
    private var pendingUri: Uri? = null
    private var pendingExifData: Map<String, String>? = null

    // スタンプの位置を割合で保持する変数を追加
    private var stampXPercent: Float = -1f // -1fは未初期化の意味
    private var stampYPercent: Float = -1f

    // ピンチズーム用
    private lateinit var camera: Camera
    private lateinit var scaleGestureDetector: ScaleGestureDetector

    /**
     * 画像の輝度を分析するための内部クラス
     * CameraXのImageAnalysis.Analyzerインターフェースを実装
     */
    private class LuminosityAnalyzer(private val listener: LumaListener) : ImageAnalysis.Analyzer {

        /**
         * ByteBufferをByteArrayに変換する拡張関数
         */
        private fun ByteBuffer.toByteArray(): ByteArray {
            rewind()    // バッファをゼロにリワインド
            val data = ByteArray(remaining())
            get(data)   // バッファをバイト配列にコピー
            return data // バイト配列を返す
        }

        /**
         * 画像を分析するメソッド
         * 画像の輝度（明るさ）を計算し、リスナーに通知する
         */
        override fun analyze(image: ImageProxy) {
            // 画像の最初のプレーンからバッファを取得
            val buffer = image.planes[0].buffer
            val data = buffer.toByteArray()
            // 各ピクセルの値を取得し、平均輝度を計算
            val pixels = data.map { it.toInt() and 0xFF }
            val luma = pixels.average()

            // 計算した輝度をリスナーに通知
            listener(luma)

            // 画像リソースを解放
            image.close()
        }
    }

    /**
     * カメラを開始するメソッド
     * CameraXを使用してカメラプレビュー、写真撮影、ビデオ録画を設定する
     */
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            try {
                // CameraProviderを取得
                val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

                // PreviewViewのサイズを取得してアスペクト比を計算
                viewFinder.post {
                    val previewViewWidth = viewFinder.width
                    val previewViewHeight = viewFinder.height
                    
                    if (previewViewWidth > 0 && previewViewHeight > 0) {
                        // PreviewViewのアスペクト比を計算
                        val previewAspectRatio = previewViewWidth.toFloat() / previewViewHeight.toFloat()
                        
                        // 一般的なカメラ解像度から、プレビューのアスペクト比に最も近い解像度を選択
                        // 高解像度を維持しつつ、アスペクト比を一致させる
                        val targetResolution = calculateTargetResolution(previewAspectRatio)
                        
                        // プレビューユースケースの設定（解像度を指定）
                        val preview = Preview.Builder()
                            .setTargetResolution(targetResolution)
                            .build()
                            .also {
                                it.setSurfaceProvider(viewFinder.surfaceProvider)
                            }
                        
                        // レコーダーの設定（ビデオ録画用）
                        val recorder = Recorder.Builder()
                            .setQualitySelector(QualitySelector.from(Quality.HIGHEST,
                                FallbackStrategy.higherQualityOrLowerThan(Quality.SD)))
                            .build()
                        videoCapture = VideoCapture.withOutput(recorder)

                        // 写真撮影用の設定（プレビューと同じ縦横比、長辺1440以下でファイルサイズを抑える）
                        val captureResolution = calculateCaptureResolution(targetResolution)
                        imageCapture = ImageCapture.Builder()
                            .setTargetResolution(captureResolution)
                            .build()

                        // デフォルトで背面カメラを選択
                        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

                        // 再バインド前にユースケースをアンバインド
                        cameraProvider.unbindAll()

                        // ユースケースをカメラにバインドし、Cameraオブジェクトを取得
                        camera = cameraProvider.bindToLifecycle(
                            this, cameraSelector, preview, imageCapture, videoCapture)
                        
                        Log.d(TAG, "カメラを正常に開始しました（プレビュー: ${targetResolution.width}x${targetResolution.height}, 撮影: ${captureResolution.width}x${captureResolution.height}, アスペクト比: $previewAspectRatio）")
                    } else {
                        // PreviewViewのサイズが取得できない場合はデフォルト設定
                        setupCameraWithDefaultAspectRatio(cameraProvider)
                    }
                }

            } catch(exc: Exception) {
                // エラーログを出力
                Log.e(TAG, "ユースケースのバインドに失敗しました", exc)
                Toast.makeText(baseContext, "カメラの開始に失敗しました", Toast.LENGTH_SHORT).show()
            }

        }, ContextCompat.getMainExecutor(this))
    }
    
    /**
     * プレビューのアスペクト比に基づいてターゲット解像度を計算するメソッド
     */
    private fun calculateTargetResolution(previewAspectRatio: Float): Size {
        // 一般的なカメラ解像度のリスト（アスペクト比順）
        val commonResolutions = listOf(
            Size(1920, 1080),  // 16:9 (1.778)
            Size(1280, 720),   // 16:9 (1.778)
            Size(3264, 2448), // 4:3 (1.333)
            Size(2592, 1944), // 4:3 (1.333)
            Size(2048, 1536), // 4:3 (1.333)
            Size(1600, 1200), // 4:3 (1.333)
            Size(1280, 960),  // 4:3 (1.333)
        )
        
        // プレビューのアスペクト比に最も近い解像度を選択
        var bestResolution = commonResolutions[0]
        var minDifference = Float.MAX_VALUE
        
        for (resolution in commonResolutions) {
            val resolutionAspectRatio = resolution.width.toFloat() / resolution.height.toFloat()
            val difference = kotlin.math.abs(previewAspectRatio - resolutionAspectRatio)
            if (difference < minDifference) {
                minDifference = difference
                bestResolution = resolution
            }
        }
        
        return bestResolution
    }
    
    /**
     * 撮影解像度を計算する
     * プレビューと同じ縦横比を保ち、長辺をMAX_CAPTURE_LONG_SIDE以下に抑えてファイルサイズを抑える
     * @param baseResolution プレビューで使っている解像度（縦横比の基準）
     * @return 長辺制限後の解像度（偶数ピクセルに丸める）
     */
    private fun calculateCaptureResolution(baseResolution: Size): Size {
        val aspectRatio = baseResolution.width.toFloat() / baseResolution.height.toFloat()
        val outW: Int
        val outH: Int
        if (aspectRatio >= 1f) {
            outW = MAX_CAPTURE_LONG_SIDE
            outH = (MAX_CAPTURE_LONG_SIDE / aspectRatio).toInt()
        } else {
            outH = MAX_CAPTURE_LONG_SIDE
            outW = (MAX_CAPTURE_LONG_SIDE * aspectRatio).toInt()
        }
        val w = (outW / 2) * 2
        val h = (outH / 2) * 2
        return Size(kotlin.math.max(2, w), kotlin.math.max(2, h))
    }
    
    /**
     * デフォルトのアスペクト比でカメラを設定するメソッド
     */
    private fun setupCameraWithDefaultAspectRatio(cameraProvider: ProcessCameraProvider) {
        try {
            // デフォルトで4:3の解像度を使用（一般的なカメラアスペクト比）
            val targetResolution = Size(3264, 2448)  // 4:3
            
            // プレビューユースケースの設定
            val preview = Preview.Builder()
                .setTargetResolution(targetResolution)
                .build()
                .also {
                    it.setSurfaceProvider(viewFinder.surfaceProvider)
                }
            
            // レコーダーの設定（ビデオ録画用）
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HIGHEST,
                    FallbackStrategy.higherQualityOrLowerThan(Quality.SD)))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)

            // 写真撮影用の設定（プレビューと同じ縦横比、長辺1440以下でファイルサイズを抑える）
            val captureResolution = calculateCaptureResolution(targetResolution)
            imageCapture = ImageCapture.Builder()
                .setTargetResolution(captureResolution)
                .build()

            // デフォルトで背面カメラを選択
            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            // 再バインド前にユースケースをアンバインド
            cameraProvider.unbindAll()

            // ユースケースをカメラにバインドし、Cameraオブジェクトを取得
            camera = cameraProvider.bindToLifecycle(
                this, cameraSelector, preview, imageCapture, videoCapture)
            
            Log.d(TAG, "カメラを正常に開始しました（プレビュー: ${targetResolution.width}x${targetResolution.height}, 撮影: ${captureResolution.width}x${captureResolution.height}）")
        } catch(exc: Exception) {
            Log.e(TAG, "カメラの設定に失敗しました", exc)
            Toast.makeText(baseContext, "カメラの開始に失敗しました", Toast.LENGTH_SHORT).show()
        }
    }
    
    /**
     * カメラを停止するメソッド
     * リソースの解放とクリーンアップを行う
     */
    private fun stopCamera() {
        try {
            // 録画中の場合は停止
            recording?.let { rec ->
                rec.stop()
                recording = null
            }
            
            // カメラのリソースを解放
            if (::camera.isInitialized) {
                camera.cameraControl.cancelFocusAndMetering()
                camera.cameraControl.setLinearZoom(0f)
            }
            
            // プレビューをクリア
            viewFinder.surfaceProvider?.let { surfaceProvider ->
                // プレビューサーフェスをクリア
                try {
                    val surface = viewFinder.holder.surface
                    if (surface.isValid) {
                        val canvas = surface.lockCanvas()
                        canvas.drawColor(android.graphics.Color.BLACK)
                        surface.unlockCanvasAndPost(canvas)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "プレビューのクリアに失敗しました: ${e.message}")
                }
            }
            
            Log.d(TAG, "カメラを正常に停止しました")
        } catch (e: Exception) {
            Log.e(TAG, "カメラの停止中にエラーが発生しました: ${e.message}", e)
        }
    }

    /**
     * アクティビティの作成時に呼ばれるメソッド
     * UIの初期化、カメラの設定、ボタンリスナーの設定を行う
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Viewの初期化
        viewFinder = findViewById(R.id.viewFinder)
        imageCaptureButton = findViewById(R.id.image_capture_button)
        videoCaptureButton = findViewById(R.id.video_capture_button)
        stampToggleButton = findViewById(R.id.stamp_toggle_button)

        // スタンプ画像オーバーレイを追加
        setupStampOverlay()

        // カメラ権限のリクエスト
        if (allPermissionsGranted()) {
            startCamera() // 権限がある場合はカメラを開始
        } else {
            // 権限がない場合はリクエスト
            ActivityCompat.requestPermissions(
                this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }

        // 写真撮影とビデオ録画ボタンのリスナーを設定
        imageCaptureButton.setOnClickListener { takePhoto() }
        videoCaptureButton.setOnClickListener { captureVideo() }
        stampToggleButton.setOnClickListener { toggleStampVisibility() }
        
        // スタンプトグルボタンの初期テキストを設定
        updateStampToggleButtonText()

        // カメラ操作用のExecutorを初期化
        cameraExecutor = Executors.newSingleThreadExecutor()

        // 位置情報マネージャーの初期化
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        // ピンチズーム用のScaleGestureDetectorを初期化
        scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (::camera.isInitialized) {
                    val zoomState = camera.cameraInfo.zoomState.value
                    val currentZoom = zoomState?.zoomRatio ?: 1f
                    val minZoom = zoomState?.minZoomRatio ?: 1f
                    val maxZoom = zoomState?.maxZoomRatio ?: 10f
                    val newZoom = (currentZoom * detector.scaleFactor).coerceIn(minZoom, maxZoom)
                    Log.d(TAG, "Zoom: $currentZoom -> $newZoom")
                    camera.cameraControl.setZoomRatio(newZoom)
                } else {
                    Log.d(TAG, "camera is not initialized yet")
                }
                return true
            }
        })
    }

    /**
     * スタンプオーバーレイを設定するメソッド
     * ドラッグ可能なスタンプをカメラプレビュー上に配置する
     */
    private fun setupStampOverlay() {
        // スタンプ用のImageViewを作成
        stampImageView = ImageView(this)
        stampImageView.setImageResource(R.drawable.stamp)
        
        // スタンプの元の画像のアスペクト比を取得
        val stampDrawable = ContextCompat.getDrawable(this, R.drawable.stamp)
        val stampBitmap = (stampDrawable as? BitmapDrawable)?.bitmap
        val stampAspectRatio = if (stampBitmap != null) {
            stampBitmap.width.toFloat() / stampBitmap.height.toFloat()
        } else {
            1.0f // デフォルト値（正方形）
        }
        
        // スタンプのサイズを画面の20%程度に設定（アスペクト比を保持）
        val displayMetrics = resources.displayMetrics
        val baseStampSize = (displayMetrics.widthPixels * 0.2).toInt()
        val stampWidth: Int
        val stampHeight: Int
        
        if (stampAspectRatio > 1.0f) {
            // 横長の場合
            stampWidth = baseStampSize
            stampHeight = (baseStampSize / stampAspectRatio).toInt()
        } else {
            // 縦長または正方形の場合
            stampWidth = (baseStampSize * stampAspectRatio).toInt()
            stampHeight = baseStampSize
        }
        
        // スタンプを含むFrameLayoutを作成
        val frameLayout = FrameLayout(this)
        frameLayout.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        
        // スタンプのレイアウトパラメータを設定（アスペクト比を保持）
        val stampParams = FrameLayout.LayoutParams(
            stampWidth,
            stampHeight
        ).apply {
            gravity = Gravity.NO_GRAVITY  // 重力を解除して自由に移動できるように
        }
        
        // スタンプをFrameLayoutに追加
        stampImageView.layoutParams = stampParams
        frameLayout.addView(stampImageView)
        
        // ドラッグとピンチジェスチャーの処理を設定
        stampImageView.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // タッチ開始時の位置を記録
                    initialX = view.x
                    initialY = view.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // 2本目の指が触れた時（ピンチ開始）
                    if (event.pointerCount == 2) {
                        initialScale = stampScale
                        initialDistance = calculateDistance(event)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount == 2) {
                        // ピンチジェスチャー（拡大縮小）
                        val currentDistance = calculateDistance(event)
                        val scale = initialScale * (currentDistance / initialDistance)
                        // スケールの制限（0.5倍から3倍まで）
                        stampScale = scale.coerceIn(0.5f, 3.0f)
                        view.scaleX = stampScale
                        view.scaleY = stampScale
                    } else {
                        // ドラッグ処理
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        view.x = initialX + dx
                        view.y = initialY + dy
                        
                        // 現在位置を保存
                        stampX = view.x
                        stampY = view.y
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    // タッチが離された時
                    if (event.pointerCount <= 1) {
                        // 最後の指が離された時
                        initialX = view.x
                        initialY = view.y
                    }
                    true
                }
                else -> false
            }
        }
        
        // カメラプレビューの親ViewGroupを取得
        val parent = viewFinder.parent as ViewGroup
        val index = parent.indexOfChild(viewFinder)
        
        // カメラプレビューを一時的に削除
        parent.removeView(viewFinder)
        
        // FrameLayoutを追加
        parent.addView(frameLayout, index)
        
        // カメラプレビューをFrameLayoutに追加
        frameLayout.addView(viewFinder, 0)
        
        // 初期位置または復元位置を設定
        stampImageView.post {
            if (stampXPercent >= 0f && stampYPercent >= 0f) {
                // 割合で復元
                stampX = frameLayout.width * stampXPercent
                stampY = frameLayout.height * stampYPercent
            } else if (stampX == 0f && stampY == 0f) {
                // 初回起動時のみデフォルト位置を設定
                stampX = frameLayout.width - stampWidth - 32f
                stampY = frameLayout.height - stampHeight - 32f
            }
            stampImageView.x = stampX
            stampImageView.y = stampY
            stampImageView.scaleX = stampScale
            stampImageView.scaleY = stampScale
            // スタンプの表示状態を復元
            stampImageView.visibility = if (isStampVisible) View.VISIBLE else View.GONE
            updateStampToggleButtonText()
        }
        // ピンチズーム用: FrameLayout全体でピンチイベントを受け取る
        frameLayout.setOnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            false
        }
    }

    /**
     * 2点間の距離を計算するメソッド
     */
    private fun calculateDistance(event: MotionEvent): Float {
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    /**
     * スタンプの表示/非表示を切り替えるメソッド
     */
    private fun toggleStampVisibility() {
        isStampVisible = !isStampVisible
        stampImageView.visibility = if (isStampVisible) View.VISIBLE else View.GONE
        updateStampToggleButtonText()
    }

    /**
     * スタンプトグルボタンのテキストを更新するメソッド
     */
    private fun updateStampToggleButtonText() {
        stampToggleButton.text = if (isStampVisible) {
            getString(R.string.hide_stamp)
        } else {
            getString(R.string.toggle_stamp)
        }
    }

    /**
     * スタンプを合成した写真を保存する
     */
    private fun takePhoto() {
        val imageCapture = imageCapture ?: return
        
        // 撮影時刻を記録（撮影ボタンが押された瞬間）
        captureTimestamp = System.currentTimeMillis()
        
        try {
            val name = SimpleDateFormat(FILENAME_FORMAT, Locale.US)
                .format(System.currentTimeMillis())
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if(Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CameraX-Image")
                }
            }
            val outputOptions = ImageCapture.OutputFileOptions
                .Builder(contentResolver,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    contentValues)
                .build()
            imageCapture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onError(exc: ImageCaptureException) {
                        Log.e(TAG, "写真の撮影に失敗しました: ${exc.message}", exc)
                        Toast.makeText(baseContext, "エラーが発生しました", Toast.LENGTH_SHORT).show()
                    }
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        try {
                            val uri = output.savedUri ?: return
                            val inputStream = contentResolver.openInputStream(uri) ?: return
                            val imageBytes = inputStream.readBytes()
                            inputStream.close()
                            
                            // EXIFから向きを取得（エラーハンドリングを強化）
                            val tempFile = File.createTempFile("temp_exif", ".jpg", cacheDir)
                            tempFile.writeBytes(imageBytes)
                            
                            var orientation = ExifInterface.ORIENTATION_NORMAL
                            try {
                                val exif = ExifInterface(tempFile.absolutePath)
                                orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                            } catch (e: Exception) {
                                Log.w(TAG, "EXIF情報の読み取りに失敗しました: ${e.message}")
                                // デフォルト値を使用
                            }
                            
                            // Bitmap生成
                            var originalBitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                            if (originalBitmap == null) {
                                Log.e(TAG, "Bitmapの生成に失敗しました")
                                Toast.makeText(baseContext, "画像の処理に失敗しました", Toast.LENGTH_SHORT).show()
                                return
                            }
                            
                            originalBitmap = when (orientation) {
                                ExifInterface.ORIENTATION_ROTATE_90 -> rotateBitmap(originalBitmap, 90f)
                                ExifInterface.ORIENTATION_ROTATE_180 -> rotateBitmap(originalBitmap, 180f)
                                ExifInterface.ORIENTATION_ROTATE_270 -> rotateBitmap(originalBitmap, 270f)
                                else -> originalBitmap
                            }
                            
                            tempFile.delete()
                            
                            val stampDrawable = ContextCompat.getDrawable(baseContext, R.drawable.stamp) ?: return
                            val stampBitmap = (stampDrawable as BitmapDrawable).bitmap
                            val resultBitmap = Bitmap.createBitmap(
                                originalBitmap.width,
                                originalBitmap.height,
                                Bitmap.Config.ARGB_8888
                            )
                            val canvas = Canvas(resultBitmap)
                            canvas.drawBitmap(originalBitmap, 0f, 0f, null)
                            
                            // スタンプが表示されている場合のみ合成する
                            if (isStampVisible) {
                                val previewView = viewFinder
                                val previewWidth = previewView.width.toFloat()
                                val previewHeight = previewView.height.toFloat()
                                
                                if (previewWidth <= 0 || previewHeight <= 0) {
                                    Log.w(TAG, "プレビューのサイズが無効です: ${previewWidth}x${previewHeight}")
                                    // デフォルト値を使用
                                    val defaultPreviewWidth = 1080f
                                    val defaultPreviewHeight = 1920f
                                    processStampOverlay(originalBitmap, stampBitmap, resultBitmap, canvas, 
                                        defaultPreviewWidth, defaultPreviewHeight)
                                } else {
                                    processStampOverlay(originalBitmap, stampBitmap, resultBitmap, canvas, 
                                        previewWidth, previewHeight)
                                }
                            }
                            
                            // 一時的に保持
                            pendingResultBitmap = resultBitmap
                            pendingOriginalBitmap = originalBitmap
                            pendingScaledStampBitmap = stampBitmap
                            pendingUri = uri
                            
                            // プレビュー画面に遷移
                            val intent = Intent(this@MainActivity, PhotoPreviewActivity::class.java)
                            intent.putExtra("resultBitmap", resultBitmap)
                            intent.putExtra("originalBitmap", originalBitmap)
                            intent.putExtra("scaledStampBitmap", stampBitmap)
                            intent.putExtra("uri", uri.toString())
                            intent.putExtra(PhotoPreviewActivity.EXTRA_USE_SMALL_SIZE, useSmallSizeForSave)
                            startActivity(intent)
                            
                        } catch (e: Exception) {
                            Log.e(TAG, "画像処理中にエラーが発生しました: ${e.message}", e)
                            Toast.makeText(baseContext, "画像の処理に失敗しました", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "写真撮影の開始に失敗しました: ${e.message}", e)
            Toast.makeText(baseContext, "写真撮影に失敗しました", Toast.LENGTH_SHORT).show()
        }
    }
    
    /**
     * スタンプのオーバーレイ処理を行うヘルパーメソッド
     */
    private fun processStampOverlay(
        originalBitmap: Bitmap,
        stampBitmap: Bitmap,
        resultBitmap: Bitmap,
        canvas: Canvas,
        previewWidth: Float,
        previewHeight: Float
    ) {
        val previewAspectRatio = previewWidth / previewHeight
        val photoAspectRatio = originalBitmap.width.toFloat() / originalBitmap.height.toFloat()
        val actualPreviewWidth: Float
        val actualPreviewHeight: Float
        val previewOffsetX: Float
        val previewOffsetY: Float
        
        if (previewAspectRatio > photoAspectRatio) {
            actualPreviewHeight = previewHeight
            actualPreviewWidth = previewHeight * photoAspectRatio
            previewOffsetX = (previewWidth - actualPreviewWidth) / 2
            previewOffsetY = 0f
        } else {
            actualPreviewWidth = previewWidth
            actualPreviewHeight = previewWidth / photoAspectRatio
            previewOffsetX = 0f
            previewOffsetY = (previewHeight - actualPreviewHeight) / 2
        }
        
        val adjustedStampX = stampX - previewOffsetX
        val adjustedStampY = stampY - previewOffsetY
        val scaleX = originalBitmap.width.toFloat() / actualPreviewWidth
        val scaleY = originalBitmap.height.toFloat() / actualPreviewHeight
        val finalX = adjustedStampX * scaleX
        val finalY = adjustedStampY * scaleY
        
        // スタンプの元のアスペクト比を取得
        val stampAspectRatio = stampBitmap.width.toFloat() / stampBitmap.height.toFloat()
        
        // プレビュー上のスタンプの実際のサイズ（スケール適用後）
        val actualStampWidth = stampImageView.width * stampScale
        val actualStampHeight = stampImageView.height * stampScale
        
        // 写真上のスタンプのサイズ（アスペクト比を保持）
        val photoStampWidth = (actualStampWidth * scaleX).toInt()
        val photoStampHeight = (actualStampHeight * scaleY).toInt()
        
        // アスペクト比を保持してスケール
        val scaledStampBitmap = Bitmap.createScaledBitmap(
            stampBitmap,
            photoStampWidth,
            photoStampHeight,
            true
        )
        
        val clampedX = finalX.coerceIn(0f, (originalBitmap.width - photoStampWidth).toFloat())
        val clampedY = finalY.coerceIn(0f, (originalBitmap.height - photoStampHeight).toFloat())
        
        canvas.drawBitmap(scaledStampBitmap, clampedX, clampedY, null)
    }

    // プレビュー用アクティビティに遷移
    private fun showPhotoPreviewActivity(stampedPhotoUri: Uri) {
        // Intentを作成してPhotoPreviewActivityに遷移
        val intent = Intent(this, PhotoPreviewActivity::class.java).apply {
            putExtra(PhotoPreviewActivity.EXTRA_PHOTO_URI, stampedPhotoUri)
            // 必要なら他の情報も渡す
            putExtra(PhotoPreviewActivity.EXTRA_STAMP_X, stampX)
            putExtra(PhotoPreviewActivity.EXTRA_STAMP_Y, stampY)
            putExtra(PhotoPreviewActivity.EXTRA_STAMP_SCALE, stampScale)
            // 撮影時刻を渡す
            putExtra(PhotoPreviewActivity.EXTRA_CAPTURE_TIMESTAMP, captureTimestamp)
            currentLocation?.let { location ->
                putExtra(PhotoPreviewActivity.EXTRA_LOCATION_LAT, location.latitude)
                putExtra(PhotoPreviewActivity.EXTRA_LOCATION_LNG, location.longitude)
                if (location.hasAltitude()) {
                    putExtra(PhotoPreviewActivity.EXTRA_LOCATION_ALT, location.altitude)
                }
                putExtra(PhotoPreviewActivity.EXTRA_LOCATION_TIME, location.time)
            }
        }
        // 一時データをクリア
        pendingResultBitmap?.recycle()
        pendingScaledStampBitmap?.recycle()
        pendingOriginalBitmap?.recycle()
        pendingResultBitmap = null
        pendingScaledStampBitmap = null
        pendingOriginalBitmap = null
        pendingUri = null
        pendingExifData = null
        // アクティビティを開始
        startActivity(intent)
    }



    /**
     * Uriからファイルパスを取得するメソッド
     * EXIF情報を設定するために必要
     */
    private fun getFilePathFromUri(uri: Uri): String? {
        try {
            // ContentResolverを使用してファイルパスを取得
            val cursor = contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val columnIndex = it.getColumnIndex(MediaStore.Images.Media.DATA)
                    if (columnIndex >= 0) {
                        return it.getString(columnIndex)
                    }
                }
            }
            
            // 通常の方法で取得できない場合は、一時ファイルを作成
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
     * ビデオを録画するメソッド
     * 録画の開始と停止を処理する
     */
    private fun captureVideo() {
        val videoCapture = this.videoCapture ?: return

        videoCaptureButton.isEnabled = false

        val curRecording = recording
        if (curRecording != null) {
            curRecording.stop()
            recording = null
            return
        }

        try {
            // 新しい録画セッションを作成して開始
            val name = SimpleDateFormat(FILENAME_FORMAT, Locale.US)
                .format(System.currentTimeMillis())
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/CameraX-Video")
                }
            }

            // MediaStoreの出力オプションを設定
            val mediaStoreOutputOptions = MediaStoreOutputOptions
                .Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(contentValues)
                .build()
            
            recording = videoCapture.output
                .prepareRecording(this, mediaStoreOutputOptions)
                .apply {
                    // 音声録音の権限がある場合は音声を有効化
                    if (PermissionChecker.checkSelfPermission(this@MainActivity,
                            Manifest.permission.RECORD_AUDIO) ==
                        PermissionChecker.PERMISSION_GRANTED)
                    {
                        withAudioEnabled()
                    }
                }
                .start(ContextCompat.getMainExecutor(this)) { recordEvent ->
                    // 録画イベントに応じた処理
                    when(recordEvent) {
                        // 録画開始時
                        is VideoRecordEvent.Start -> {
                            videoCaptureButton.apply {
                                text = getString(R.string.stop_capture)
                                isEnabled = true
                            }
                        }
                        // 録画終了時
                        is VideoRecordEvent.Finalize -> {
                            if (!recordEvent.hasError()) {
                                // 成功メッセージを表示
                                val msg = "ビデオの録画に成功しました: " +
                                        "${recordEvent.outputResults.outputUri}"
                                Toast.makeText(baseContext, msg, Toast.LENGTH_SHORT)
                                    .show()
                                Log.d(TAG, msg)
                            } else {
                                // エラー処理
                                recording?.close()
                                recording = null
                                Log.e(TAG, "ビデオの録画がエラーで終了しました: " +
                                        "${recordEvent.error}")
                                Toast.makeText(baseContext, "ビデオ録画でエラーが発生しました", Toast.LENGTH_SHORT).show()
                            }
                            // ボタンテキストを「録画開始」に戻す
                            videoCaptureButton.apply {
                                text = getString(R.string.start_capture)
                                isEnabled = true
                            }
                        }
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "ビデオ録画の開始に失敗しました: ${e.message}", e)
            Toast.makeText(baseContext, "ビデオ録画に失敗しました", Toast.LENGTH_SHORT).show()
            videoCaptureButton.isEnabled = true
        }
    }

    /**
     * 必要な権限がすべて許可されているかチェックするメソッド
     */
    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(
            baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * アクティビティが破棄されるときに呼ばれるメソッド
     * リソースの解放を行う
     */
    override fun onDestroy() {
        super.onDestroy()
        try {
            // カメラを停止
            stopCamera()
            
            // カメラExecutorをシャットダウン
            cameraExecutor.shutdown()
            
            // 位置情報の更新を停止
            stopLocationUpdates()
            
            Log.d(TAG, "アクティビティのリソースを正常に解放しました")
        } catch (e: Exception) {
            Log.e(TAG, "onDestroyでのリソース解放に失敗しました: ${e.message}", e)
        }
    }

    /**
     * 権限リクエストの結果を処理するメソッド
     */
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults:
        IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                // 権限が許可された場合はカメラを開始
                startCamera()
            } else {
                // 権限が拒否された場合はメッセージを表示してアプリを終了
                Toast.makeText(this,
                    "ユーザーによって権限が許可されませんでした。",
                    Toast.LENGTH_SHORT).show()
                finish()
            }
        } else if (requestCode == LOCATION_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && 
                grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // 位置情報の権限が許可された場合は位置情報の取得を開始
                startLocationUpdates()
            } else {
                // 位置情報の権限が拒否された場合はメッセージを表示
                Toast.makeText(this,
                    "位置情報の権限が許可されていないため、位置情報は記録されません。",
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 写真保存後に位置情報を表示する機能を追加
     */
    private fun showLocationInfo() {
        currentLocation?.let { location ->
            val latitude = location.latitude
            val longitude = location.longitude
            
            // 緯度・経度を表示
            val locationInfo = "位置情報: 緯度 ${latitude}, 経度 ${longitude}"
            
            // アラートダイアログで表示
            AlertDialog.Builder(this)
                .setTitle("撮影位置情報")
                .setMessage(locationInfo)
                .setPositiveButton("地図で見る") { _, _ ->
                    // 地図アプリで位置を表示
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
        } ?: Toast.makeText(this, "位置情報がありません", Toast.LENGTH_SHORT).show()
    }

    /**
     * アクティビティが再開されたときに呼ばれるメソッド
     * カメラを再開し、位置情報の取得を開始する
     */
    override fun onResume() {
        super.onResume()
        try {
            // 権限が許可されている場合はカメラを開始
            if (allPermissionsGranted()) {
                startCamera()
                // 位置情報の取得を開始
                startLocationUpdates()
            }
        } catch (e: Exception) {
            Log.e(TAG, "onResumeでのカメラ再開に失敗しました: ${e.message}", e)
        }
    }
    
    /**
     * アクティビティが一時停止したときに呼ばれるメソッド
     * カメラのリソースを適切に管理する
     */
    override fun onPause() {
        super.onPause()
        try {
            // カメラを停止
            stopCamera()
        } catch (e: Exception) {
            Log.e(TAG, "onPauseでのカメラ停止に失敗しました: ${e.message}", e)
        }
    }
    
    /**
     * 位置情報の更新を開始するメソッド
     */
    private fun startLocationUpdates() {
        try {
            // 位置情報の権限が許可されているか確認
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_FINE_LOCATION) == 
                PackageManager.PERMISSION_GRANTED) {
                
                // GPSプロバイダから位置情報を取得（精度高）
                if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 
                        10000,  // 10秒ごとに更新
                        10f,    // 10メートル以上移動したら更新
                        locationListener
                    )
                    
                    // 最後に取得した位置情報を取得
                    val lastKnownLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    if (lastKnownLocation != null) {
                        currentLocation = lastKnownLocation
                        Log.d(TAG, "最後に取得した位置情報: ${lastKnownLocation.latitude}, ${lastKnownLocation.longitude}")
                    }
                }
                
                // ネットワークプロバイダからも取得（バックアップ）
                if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 
                        10000,  // 10秒ごとに更新
                        10f,    // 10メートル以上移動したら更新
                        locationListener
                    )
                    
                    // GPSで取得できなかった場合はネットワークから取得
                    if (currentLocation == null) {
                        val networkLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                        if (networkLocation != null) {
                            currentLocation = networkLocation
                            Log.d(TAG, "ネットワークから取得した位置情報: ${networkLocation.latitude}, ${networkLocation.longitude}")
                        }
                    }
                }
            } else {
                // 位置情報の権限がない場合は要求
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    LOCATION_PERMISSION_REQUEST
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "位置情報の取得に失敗しました: ${e.message}", e)
        }
    }
    
    /**
     * 位置情報の更新を停止するメソッド
     */
    private fun stopLocationUpdates() {
        try {
            locationManager.removeUpdates(locationListener)
        } catch (e: Exception) {
            Log.e(TAG, "位置情報の更新停止に失敗しました: ${e.message}", e)
        }
    }

    /**
     * 緯度・経度をEXIF形式の文字列に変換するメソッド
     * EXIF形式: 度,分,秒 (例: "35/1,40/1,30/1")
     */
    private fun convertToExifLatLong(value: Double): String {
        val degrees = value.toInt()
        val minutes = ((value - degrees) * 60.0).toInt()
        val seconds = ((value - degrees) * 60.0 - minutes) * 60.0
        
        return "$degrees/1,$minutes/1,${seconds.toInt()}/1"
    }

    // Bitmapを回転するユーティリティ関数
    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix()
        matrix.postRotate(degrees)
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }


    /**
     * アクティビティの状態を保存するメソッド
     * 画面回転時にスタンプの位置情報を割合で保持する
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val parent = stampImageView.parent as? ViewGroup
        if (parent != null && parent.width > 0 && parent.height > 0) {
            stampXPercent = stampImageView.x / parent.width
            stampYPercent = stampImageView.y / parent.height
        }
        outState.putFloat("stampXPercent", stampXPercent)
        outState.putFloat("stampYPercent", stampYPercent)
        outState.putFloat("stampScale", stampScale)
        outState.putBoolean("isStampVisible", isStampVisible)
    }

    /**
     * アクティビティの状態を復元するメソッド
     * 画面回転後にスタンプの位置情報を割合で復元する
     */
    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        stampXPercent = savedInstanceState.getFloat("stampXPercent", -1f)
        stampYPercent = savedInstanceState.getFloat("stampYPercent", -1f)
        stampScale = savedInstanceState.getFloat("stampScale", stampScale)
        isStampVisible = savedInstanceState.getBoolean("isStampVisible", true)
        // スタンプの位置と表示状態はsetupStampOverlayのpost内で復元
    }

    /**
     * 定数とアプリ全体で使用される値を定義するコンパニオンオブジェクト
     */
    companion object {
        // ログ用のタグ
        private const val TAG = "CameraXApp"
        // ファイル名のフォーマット
        private const val FILENAME_FORMAT = "yyyy-MM-dd-HH-mm-ss-SSS"
        // 権限リクエストコード
        private const val REQUEST_CODE_PERMISSIONS = 10
        // 位置情報の権限リクエストコード
        private const val LOCATION_PERMISSION_REQUEST = 20
        // 必要な権限のリスト - 位置情報の権限を追加
        private val REQUIRED_PERMISSIONS =
            mutableListOf (
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION  // 詳細な位置情報の権限
            ).apply {
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }.toTypedArray()
    }
}