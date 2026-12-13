#include <jni.h>
#include <unistd.h>
#include <sstream>
#include <string>

#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/video/tracking.hpp>
#include <opencv2/ximgproc/edge_filter.hpp>
#include <opencv2/videostab/motion_stabilizing.hpp>
#include <opencv2/videostab/wobble_suppression.hpp>
#include <opencv2/videostab/inpainting.hpp>
#include <opencv2/videostab/deblurring.hpp>

#include <Eigen/Core>
#include <Eigen/Dense>
#include <GLES3/gl32.h>
#include <EGL/egl.h>

extern "C" JNIEXPORT jstring JNICALL
Java_com_motionvault_app_NativeMotionCore_nativeProbeEngines(JNIEnv* env, jobject /* thiz */) {
    // Verify OpenCV videostab + ximgproc + Eigen 3 instantiation at runtime
    bool videostabOk = false;
    bool eigenOk = false;
    bool guidedFilterOk = false;

    try {
        auto filter = cv::makePtr<cv::videostab::GaussianMotionFilter>(15);
        auto wobble = cv::makePtr<cv::videostab::MoreAccurateMotionWobbleSuppressor>();
        auto inpainter = cv::makePtr<cv::videostab::MotionInpainter>();
        auto deblurrer = cv::makePtr<cv::videostab::WeightingDeblurrer>();
        videostabOk = (filter != nullptr && wobble != nullptr && inpainter != nullptr && deblurrer != nullptr);

        // Quick 16x16 Guided Filter sanity check
        cv::Mat dummyGuide(16, 16, CV_8UC3, cv::Scalar(128, 128, 128));
        cv::Mat dummyMask(16, 16, CV_8UC1, cv::Scalar(255));
        cv::Mat dummyOut;
        cv::ximgproc::guidedFilter(dummyGuide, dummyMask, dummyOut, 2, 1e-2);
        guidedFilterOk = !dummyOut.empty();

        // Quick Eigen 3x3 SVD sanity check (used in Subspace CPW / Homography)
        Eigen::Matrix3f m = Eigen::Matrix3f::Identity();
        Eigen::JacobiSVD<Eigen::Matrix3f> svd(m);
        eigenOk = (svd.singularValues().size() == 3);
    } catch (...) {
        videostabOk = false;
    }

    long pageSize = sysconf(_SC_PAGESIZE);

    std::ostringstream oss;
    oss << "{"
        << "\"opencv_version\":\"" << CV_VERSION << "\","
        << "\"videostab_ready\":" << (videostabOk ? "true" : "false") << ","
        << "\"guided_filter_ready\":" << (guidedFilterOk ? "true" : "false") << ","
        << "\"eigen_version\":\"" << EIGEN_WORLD_VERSION << "." << EIGEN_MAJOR_VERSION << "." << EIGEN_MINOR_VERSION << "\","
        << "\"eigen_ready\":" << (eigenOk ? "true" : "false") << ","
        << "\"simd_target\":\"arm64-v8a (ARMv8.2-A FP16+DotProd)\","
        << "\"kernel_page_size_bytes\":" << pageSize
        << "}";

    return env->NewStringUTF(oss.str().c_str());
}
