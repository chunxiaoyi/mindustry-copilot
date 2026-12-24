package claudectl;

/** A refusal that is explained to the caller. */
public class CmdError extends RuntimeException{
    public CmdError(String msg){
        super(msg, null, false, false);
    }
}
