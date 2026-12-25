package consumer

import com.k2fsa.sherpa.onnx.VersionInfo

fun main() {
    val sherpa = VersionInfo.getVersion()
    val onnx = VersionInfo.getOnnxruntimeVersion()
    println("Loaded sherpa-onnx $sherpa with ONNX Runtime $onnx")
    check(sherpa.removePrefix("v") == "2.0.1")
    check(onnx == "1.28.2")
}
