package eu.codeflash.navirasozials.core;

public final class Call {
	public enum State { RINGING, INCOMING, LIVE }

	public final String id;
	public final String peer;
	public State state;
	java.security.KeyPair fresh;
	String theirFresh = "";
	public long since = System.currentTimeMillis();

	Call(String id, String peer, State state) {
		this.id = id;
		this.peer = peer;
		this.state = state;
	}
}
