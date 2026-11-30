#import "SecureCapture.h"

#import <React/RCTUtils.h>

#if __has_include(<SecureCapture/SecureCapture-Swift.h>)
#import <SecureCapture/SecureCapture-Swift.h>
#else
#import "SecureCapture-Swift.h"
#endif

@implementation SecureCapture {
  SecureCaptureImpl *_impl;
}

- (instancetype)init
{
  if (self = [super init]) {
    _impl = [SecureCaptureImpl new];
  }
  return self;
}

+ (NSString *)moduleName
{
  return @"SecureCapture";
}

+ (BOOL)requiresMainQueueSetup
{
  return NO;
}

- (void)captureDocument:(NSDictionary *)options
                resolve:(RCTPromiseResolveBlock)resolve
                 reject:(RCTPromiseRejectBlock)reject
{
  SecureCaptureImpl *impl = _impl;
  dispatch_async(dispatch_get_main_queue(), ^{
    [impl captureDocument:options
                presenter:RCTPresentedViewController()
                  resolve:resolve
                   reject:reject];
  });
}

- (void)analyzeImage:(NSString *)uri
             resolve:(RCTPromiseResolveBlock)resolve
              reject:(RCTPromiseRejectBlock)reject
{
  [_impl analyzeImage:uri resolve:resolve reject:reject];
}

- (void)discardCapture:(NSString *)uri
               resolve:(RCTPromiseResolveBlock)resolve
                reject:(RCTPromiseRejectBlock)reject
{
  [_impl discardCapture:uri resolve:resolve reject:reject];
}

- (void)wipeTempFiles:(RCTPromiseResolveBlock)resolve
               reject:(RCTPromiseRejectBlock)reject
{
  [_impl wipeTempFiles:resolve reject:reject];
}

- (void)saveSecure:(NSString *)uri
 requireBiometrics:(BOOL)requireBiometrics
           resolve:(RCTPromiseResolveBlock)resolve
            reject:(RCTPromiseRejectBlock)reject
{
  [_impl saveSecure:uri requireBiometrics:requireBiometrics resolve:resolve reject:reject];
}

- (void)readSecure:(NSString *)itemId
            output:(NSString *)output
       promptTitle:(NSString *)promptTitle
    promptSubtitle:(NSString *)promptSubtitle
      promptCancel:(NSString *)promptCancel
           resolve:(RCTPromiseResolveBlock)resolve
            reject:(RCTPromiseRejectBlock)reject
{
  // iOS has no subtitle in the Face ID / Touch ID prompt, so it is not passed on.
  [_impl readSecure:itemId
             output:output
        promptTitle:promptTitle
       promptCancel:promptCancel
            resolve:resolve
             reject:reject];
}

- (void)deleteSecure:(NSString *)itemId
             resolve:(RCTPromiseResolveBlock)resolve
              reject:(RCTPromiseRejectBlock)reject
{
  [_impl deleteSecure:itemId resolve:resolve reject:reject];
}

- (void)listSecure:(RCTPromiseResolveBlock)resolve
            reject:(RCTPromiseRejectBlock)reject
{
  [_impl listSecure:resolve reject:reject];
}

- (void)isBiometricAvailable:(RCTPromiseResolveBlock)resolve
                      reject:(RCTPromiseRejectBlock)reject
{
  [_impl isBiometricAvailable:resolve reject:reject];
}

- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:
    (const facebook::react::ObjCTurboModule::InitParams &)params
{
  return std::make_shared<facebook::react::NativeSecureCaptureSpecJSI>(params);
}

@end
