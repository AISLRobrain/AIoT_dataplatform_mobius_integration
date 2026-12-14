package aisl.ksensor.servicemanager.common.exception;

import aisl.ksensor.servicemanager.common.code.ServiceManagerCode.ErrorCode;

public class IoTPlatformException extends BaseException {

    private static final long serialVersionUID = 7702519831402154875L;

    public IoTPlatformException( ErrorCode errorCode ) {
        super( errorCode );
    }

    public IoTPlatformException( ErrorCode errorCode, String msg ) {
        super( errorCode, msg );
        this.errorCode = errorCode;
    }

    public IoTPlatformException( ErrorCode errorCode, Throwable throwable ) {
        super( errorCode, throwable );
        this.errorCode = errorCode;
    }

    public IoTPlatformException( ErrorCode errorCode, String msg, Throwable throwable ) {
        super( errorCode, msg, throwable );
        this.errorCode = errorCode;
    }
}
