#import "ProBrain.h"
#import <onnxruntime/onnxruntime_c_api.h>

@implementation ProBrain { const OrtApi *_ort; OrtEnv *_env; OrtSession *_session; OrtMemoryInfo *_memory; }

/// YES if all went well; otherwise the words of the runtime are put into the error.
static BOOL fine(const OrtApi *ort, OrtStatus *status, NSError **error) {
  if (!status) return YES;
  if (error) *error = [NSError errorWithDomain:@"ProBrain" code:ort->GetErrorCode(status) userInfo:@{ NSLocalizedDescriptionKey: @(ort->GetErrorMessage(status)) }];
  ort->ReleaseStatus(status); return NO;
}

- (nullable instancetype)initWithPath:(NSString *)path threads:(int)threads error:(NSError **)error {
  if (!(self = [super init])) return nil;
  _ort = OrtGetApiBase()->GetApi(ORT_API_VERSION); if (!_ort) return nil;
  OrtSessionOptions *options = NULL;
  BOOL good = fine(_ort, _ort->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "pro", &_env), error) && fine(_ort, _ort->CreateSessionOptions(&options), error)
    && fine(_ort, _ort->SetIntraOpNumThreads(options, threads), error) && fine(_ort, _ort->SetSessionGraphOptimizationLevel(options, ORT_ENABLE_ALL), error)
    && fine(_ort, _ort->CreateSession(_env, path.fileSystemRepresentation, options, &_session), error) && fine(_ort, _ort->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &_memory), error);
  if (options) _ort->ReleaseSessionOptions(options);
  return good ? self : nil;
}

- (nullable NSData *)think:(NSData *)input side:(NSInteger)side error:(NSError **)error {
  const int64_t shape[] = { 1, 3, side, side }; const char *in[] = { "image" }, *out[] = { "depth" };
  OrtValue *picture = NULL, *answer = NULL; OrtTensorTypeAndShapeInfo *info = NULL; float *near = NULL; size_t count = 0; NSData *found = nil;
  if (fine(_ort, _ort->CreateTensorWithDataAsOrtValue(_memory, (void *)input.bytes, input.length, shape, 4, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &picture), error)
      && fine(_ort, _ort->Run(_session, NULL, in, (const OrtValue *const *)&picture, 1, out, 1, &answer), error)
      && fine(_ort, _ort->GetTensorTypeAndShape(answer, &info), error) && fine(_ort, _ort->GetTensorShapeElementCount(info, &count), error)
      && fine(_ort, _ort->GetTensorMutableData(answer, (void **)&near), error)) found = [NSData dataWithBytes:near length:count * sizeof(float)];
  if (info) _ort->ReleaseTensorTypeAndShapeInfo(info); if (answer) _ort->ReleaseValue(answer); if (picture) _ort->ReleaseValue(picture);
  return found;
}

- (void)dealloc { if (!_ort) return; if (_session) _ort->ReleaseSession(_session); if (_memory) _ort->ReleaseMemoryInfo(_memory); if (_env) _ort->ReleaseEnv(_env); }
@end
