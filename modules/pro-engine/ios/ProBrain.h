#import <Foundation/Foundation.h>
NS_ASSUME_NONNULL_BEGIN
/// Runs the depth model with the C interface of ONNX Runtime: the picture goes in as "image", nearness comes out as "depth".
@interface ProBrain : NSObject
- (nullable instancetype)initWithPath:(NSString *)path threads:(int)threads error:(NSError **)error;
/// `input` holds 3 * side * side floats, colour after colour.
- (nullable NSData *)think:(NSData *)input side:(NSInteger)side error:(NSError **)error;
@end
NS_ASSUME_NONNULL_END
